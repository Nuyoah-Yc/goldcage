# 在 Windows 本机读取硬件型号。默认输出 JSON，也可用 -OutputFile 指定一个新文件。
param([string]$OutputFile)

$ErrorActionPreference = 'Stop'

# 只请求需要的属性，不使用远程会话。部分机型没有显示器或存储提供程序。
function Read-HardwareClass {
    param([string]$ClassName, [string[]]$Property, [string]$Namespace = 'root/cimv2', [string]$Filter)
    $query = @{ ClassName = $ClassName; Namespace = $Namespace; Property = $Property }
    if ($Filter) { $query.Filter = $Filter }
    try { Get-CimInstance @query -ErrorAction Stop | Select-Object -Property $Property }
    catch { return }
}

function Format-HardwareModel([string]$Value) {
    $text = ($Value -replace '[\p{Cc}\s]+', ' ').Trim()
    if (!$text) { return 'Unknown' }
    if ($text.Length -gt 128) {
        $length = if ([char]::IsHighSurrogate($text[127])) { 127 } else { 128 }
        $text = $text.Substring(0, $length).TrimEnd()
    }
    return $text
}

$processors = @(Read-HardwareClass Win32_Processor Name,NumberOfCores,NumberOfLogicalProcessors)
$cores = 0
$logical = 0
foreach ($processor in $processors) {
    $physical = [int]$processor.NumberOfCores
    $threads = [int]$processor.NumberOfLogicalProcessors
    if ($physical -lt 1 -or $threads -lt $physical -or $threads -gt 2 * $physical) {
        throw '无法确定处理器的物理核心数或逻辑处理器数。'
    }
    $cores += $physical
    $logical += $threads
}
if ($cores -lt 1 -or $cores -gt 256) { throw '无法读取处理器信息，或物理核心总数超出 1 到 256。' }

$disk = Read-HardwareClass MSFT_Disk FriendlyName,Size -Namespace 'root/Microsoft/Windows/Storage' -Filter 'IsBoot = TRUE' |
    Select-Object -First 1
$diskName = $disk.FriendlyName
if (!$disk.Size) {
    $disk = Read-HardwareClass Win32_DiskDrive Index,Model,Size -Filter "MediaType = 'Fixed hard disk media'" |
        Sort-Object Index | Select-Object -First 1
    $diskName = $disk.Model
}
$size = [math]::Round(([double]$disk.Size / 1GB), [MidpointRounding]::AwayFromZero)
if ($size -lt 1 -or $size -gt 1048576) { throw '无法读取系统盘或固定磁盘容量，或容量超出 1 到 1048576 GiB。' }

$board = Read-HardwareClass Win32_BaseBoard Manufacturer,Product | Select-Object -First 1
$hardware = [ordered]@{
    cpuModel = Format-HardwareModel $processors[0].Name
    cpuCores = $cores
    threadsPerCore = if ($logical -gt $cores) { 2 } else { 1 }
    diskModel = Format-HardwareModel $diskName
    diskSizeGb = [int]$size
    boardVendor = Format-HardwareModel $board.Manufacturer
    boardName = Format-HardwareModel $board.Product
}
# 混合架构可能只有部分核心支持双线程。
if ($logical -ne $cores * $hardware.threadsPerCore) { $hardware.logicalProcessors = $logical }

$memory = Read-HardwareClass Win32_PhysicalMemory Capacity | Measure-Object -Property Capacity -Sum
if ($memory.Sum -ge 1MB) { $hardware.memoryMb = [int]($memory.Sum / 1MB) }
$hardware.networkAdapters = @(Read-HardwareClass Win32_NetworkAdapter Name -Filter 'PhysicalAdapter = TRUE' |
    Select-Object -First 16 | ForEach-Object { Format-HardwareModel $_.Name })
$hardware.gpuModels = @(Read-HardwareClass Win32_VideoController Name |
    Select-Object -First 16 | ForEach-Object { Format-HardwareModel $_.Name })
$hardware.monitors = @(Read-HardwareClass WmiMonitorID UserFriendlyName -Namespace 'root/wmi' -Filter 'Active = TRUE' |
    Select-Object -First 16 | ForEach-Object { Format-HardwareModel (-join [char[]]$_.UserFriendlyName) })
if (!$hardware.monitors.Count) {
    $hardware.monitors = @(Read-HardwareClass Win32_DesktopMonitor Name |
        Select-Object -First 16 | ForEach-Object { Format-HardwareModel $_.Name })
}

$json = ConvertTo-Json -InputObject $hardware -Depth 4 -Compress
$utf8 = [Text.UTF8Encoding]::new($false)
if (!$OutputFile) {
    $previous = [Console]::OutputEncoding
    try {
        [Console]::OutputEncoding = $utf8
        Write-Output $json
    } finally { [Console]::OutputEncoding = $previous }
    return
}
$path = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputFile)
if ($path.StartsWith('\\')) { throw '请使用本地文件路径。' }
$bytes = $utf8.GetBytes($json + [Environment]::NewLine)
$stream = [IO.File]::Open($path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
try { $stream.Write($bytes, 0, $bytes.Length) }
finally { $stream.Dispose() }
