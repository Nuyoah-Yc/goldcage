# 仅使用模拟的 CIM 数据，在 Windows PowerShell 5.1 或 PowerShell 7 下运行。
$ErrorActionPreference = 'Stop'
$collector = Join-Path $PSScriptRoot 'collect.ps1'
function Assert-HardwareTest($Value, $Message) {
    if (!$Value) { throw $Message }
}

function Get-CimInstance {
    [CmdletBinding()]
    param($ClassName, [string[]]$Property, $Filter, $Namespace)
    if (!$Property -or ($Property -join ',') -match 'Serial|MacAddress|GUID|Hostname|IPAddress|UUID|\*') {
        $script:unexpected = $true
    }
    switch ($ClassName) {
        'Win32_Processor' {
            if ($scenario -eq 'noCpu') { return }
            $threads = if ($scenario -eq 'mixed') { 10 } else { 12 }
            1..2 | ForEach-Object {
                [pscustomobject]@{ Name = " TEST  Cpu  "; NumberOfCores = 6; NumberOfLogicalProcessors = $threads }
            }
        }
        'MSFT_Disk' {
            if ($Filter -ne 'IsBoot = TRUE') { $script:unexpected = $true }
            if ($scenario -ne 'mixed') { throw '存储提供程序不可用' }
            [pscustomobject]@{ FriendlyName = '  SSD 测试盘 '; Size = 1025GB; SerialNumber = 'PRIVATE' }
        }
        'Win32_DiskDrive' {
            if ($Filter -ne "MediaType = 'Fixed hard disk media'") { $script:unexpected = $true }
            if ($scenario -eq 'noDisk') { return }
            [pscustomobject]@{ Index = 2; Model = 'Second'; Size = 2TB }
            [pscustomobject]@{ Index = 1; Model = 'First'; Size = 512GB }
        }
        'Win32_BaseBoard' {
            if ($scenario -eq 'mixed') {
                [pscustomobject]@{ Manufacturer = 'ACME'; Product = "Main" + [char]0 + 'Board'; SerialNumber = 'PRIVATE' }
            }
        }
        'Win32_PhysicalMemory' {
            if ($scenario -eq 'mixed') { 1..2 | ForEach-Object { [pscustomobject]@{ Capacity = 8GB } } }
        }
        'Win32_NetworkAdapter' {
            if ($Filter -ne 'PhysicalAdapter = TRUE') { $script:unexpected = $true }
            1..17 | ForEach-Object { [pscustomobject]@{ Name = "LAN $_"; MACAddress = 'PRIVATE' } }
        }
        'Win32_VideoController' { [pscustomobject]@{ Name = 'A' * 140 } }
        'WmiMonitorID' {
            if ($Namespace -ne 'root/wmi' -or $Filter -ne 'Active = TRUE') { $script:unexpected = $true }
            if ($scenario -ne 'mixed') { throw 'WMI 不可用' }
            [pscustomobject]@{ UserFriendlyName = [uint16[]][char[]]('显示器' + [char]0); InstanceName = 'PRIVATE' }
        }
        'Win32_DesktopMonitor' { [pscustomobject]@{ Name = 'Fallback' } }
        default { $script:unexpected = $true }
    }
}

$script:unexpected = $false
$scenario = 'mixed'
$json = & $collector
$row = $json | ConvertFrom-Json
Assert-HardwareTest ($json -notmatch 'PRIVATE') '输出包含未请求的数据'
Assert-HardwareTest ($row.cpuModel -ceq 'TEST Cpu' -and $row.cpuCores -eq 12 -and $row.threadsPerCore -eq 2 -and $row.logicalProcessors -eq 20) '混合 CPU 核心数错误'
Assert-HardwareTest ($row.diskModel -ceq 'SSD 测试盘' -and $row.diskSizeGb -eq 1025) '系统盘选择或换算错误'
Assert-HardwareTest ($row.boardVendor -eq 'ACME' -and $row.boardName -eq 'Main Board') '主板型号未清理'
Assert-HardwareTest ($row.memoryMb -eq 16384 -and $row.networkAdapters.Count -eq 16) '内存或网卡信息错误'
Assert-HardwareTest ($row.gpuModels -is [array] -and $row.gpuModels[0].Length -eq 128 -and $row.monitors[0] -eq '显示器') '显卡或显示器型号错误'

$scenario = 'fallback'
$file = Join-Path ([IO.Path]::GetTempPath()) ("goldcage-" + [IO.Path]::GetRandomFileName())
& $collector -OutputFile $file
try {
    $text = [IO.File]::ReadAllText($file, [Text.UTF8Encoding]::new($false, $true))
    $row = $text | ConvertFrom-Json
    Assert-HardwareTest ($row.diskModel -eq 'First' -and $row.diskSizeGb -eq 512 -and $row.monitors[0] -eq 'Fallback') '备用查询错误'
    Assert-HardwareTest ($row.boardName -eq 'Unknown' -and !$row.logicalProcessors -and !$row.memoryMb) '不应虚构硬件参数'
    $failed = $false
    try { & $collector -OutputFile $file } catch { $failed = $true }
    Assert-HardwareTest ($failed -and [IO.File]::ReadAllText($file) -ceq $text) '不应覆盖已有文件'
} finally {
    if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file }
}
foreach ($scenario in 'noCpu','noDisk') {
    $failed = $false
    try { $null = & $collector } catch { $failed = $true }
    Assert-HardwareTest $failed "缺少数值时没有报错 $scenario"
}
Assert-HardwareTest (!$script:unexpected) '请求了不需要的 CIM 属性或类'
Write-Output 'Windows 硬件采集模拟测试通过。'
