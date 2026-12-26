# GoldCage Windows 控制脚本（由同目录的 .bat 调用）
#   -Action start  ：已在运行就直接打开窗口；否则启动（第一次运行、或保存的目录在这台电脑上不存在时询问目录）
#   -Action config ：重新设置目录，然后重启
#   -Action rebuild：拉取固定摘要的基础镜像并重建桌面镜像，然后重启（由 rebuild.bat 调用）
param([ValidateSet('start', 'config', 'rebuild', 'stop', 'update', 'check')][string]$Action = 'start')

function Fail($msg) {
    Write-Host ""
    Write-Host "✗ $msg" -ForegroundColor Red
    exit 1
}

# ---------- .env 读写（保持 UTF-8 无 BOM、LF 换行，docker compose 才能正确读取）----------
function Get-EnvLines { return @(Get-Content -LiteralPath $EnvFile -Encoding UTF8) }

function Get-EnvValue([string]$Key) {
    $line = Get-EnvLines | Where-Object { $_ -match "^$Key=" } | Select-Object -Last 1
    if ($null -eq $line) { return $null }          # 没有配置过
    return $line.Substring($Key.Length + 1)        # 可能是空字符串
}

# 与 Compose 使用相同的优先级，避免检查、写入不同实例的代理配置。
function Get-ComposeValue([string]$Key) {
    $value = [Environment]::GetEnvironmentVariable($Key)
    if ($null -ne $value) { return $value }
    return ([string](Get-EnvValue $Key)).Trim().Trim('"').Trim("'")
}

function Test-MihomoEnabled {
    $profiles = (Get-ComposeValue 'COMPOSE_PROFILES') -split '\s*,\s*'
    return ($profiles -ccontains 'mihomo' -or $profiles -contains '*')
}

function Test-WindowsMihomoEnabled {
    if ((Get-ComposeValue 'MIHOMO_WINDOWS') -ne '1') { return $false }
    if (Test-MihomoEnabled) { Fail 'MIHOMO_WINDOWS=1 与 COMPOSE_PROFILES=mihomo 不能同时启用。' }
    return $true
}

function Invoke-WindowsMihomo([ValidateSet('start', 'stop', 'status')][string]$Operation) {
    if (-not (Get-Command python -ErrorAction SilentlyContinue)) { Fail 'Windows 版 Mihomo 需要 Python。' }
    python -B (Join-Path $Root 'mihomo/native.py') $Operation
    if ($LASTEXITCODE -ne 0) { Fail "Windows 版 Mihomo 执行 $Operation 失败，请检查上面的错误信息。" }
}

function Set-EnvValue([string]$Key, [string]$Value) {
    $lines = [System.Collections.Generic.List[string]]::new()
    foreach ($l in Get-EnvLines) { $lines.Add($l) }
    # 和读取时一样，优先更新最后一个生效值，避免模板里的注释挡住用户追加的设置。
    $index = -1
    for ($i = $lines.Count - 1; $i -ge 0; $i--) {
        if ($lines[$i] -match "^$Key=") { $index = $i; break }
        if ($index -lt 0 -and $lines[$i] -match "^#$Key=") { $index = $i }
    }
    if ($index -ge 0) { $lines[$index] = "$Key=$Value" } else { $lines.Add("$Key=$Value") }
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [IO.File]::WriteAllText($EnvFile, (($lines -join "`n") + "`n"), $utf8NoBom)
}

# .env 含桌面密码和订阅管理密钥。C 盘根目录下新建的文件夹默认允许本机其他账号读写，这里收紧为当前用户、系统和管理员。
function Protect-EnvFile {
    $me = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    icacls $EnvFile /inheritance:r /grant:r "*${me}:(F)" '*S-1-5-18:(F)' '*S-1-5-32-544:(F)' *> $null
    if ($LASTEXITCODE -ne 0) { Write-Host "  ⚠ 无法限制 $EnvFile 的访问权限，本机其他账号可能读到其中的密码。" -ForegroundColor Yellow }
}

# ---------- 目录询问 ----------
function Clean-Path([string]$p) {
    $p = $p.Trim().Trim('"').Trim("'").Trim()
    $p = $p -replace '\\', '/'
    if ($p.Length -gt 3) { $p = $p.TrimEnd('/') }
    return $p
}

function Ask-Dir([string]$Key, [string]$Desc, [string]$Default, [bool]$AllowEmpty, [bool]$Force, [string[]]$Note = @()) {
    $cur = Get-EnvValue $Key
    $curExists = ($cur) -and (Test-Path -LiteralPath $cur -PathType Container)
    $curIsInternal = ($null -ne $cur) -and ($cur -eq '') -and $AllowEmpty

    if (-not $Force) {
        if ($curExists -or $curIsInternal) { return }
    }

    $keep = $Default
    if ($curExists) { $keep = $cur }
    elseif ($curIsInternal) { $keep = '-' }

    # 需要提问时才显示说明（已经设置过就直接返回，不打印）
    foreach ($line in $Note) { Write-Host "  $line" -ForegroundColor DarkGray }
    while ($true) {
        Write-Host ""
        Write-Host "【$Desc】" -ForegroundColor Cyan
        if ($keep -eq '-') { Write-Host "  直接回车使用：Docker 内部存储" } else { Write-Host "  直接回车使用：$keep" }
        if ($AllowEmpty) { Write-Host "  输入 - 表示不放在真机，存在 Docker 内部存储里" }
        Write-Host "  也可以把文件夹直接拖进这个窗口"
        $ans = Clean-Path (Read-Host "  请输入目录路径")
        if ($ans -eq '') { $ans = $keep }

        if ($ans -eq '-' -and $AllowEmpty) {
            Set-EnvValue $Key ''
            Write-Host "  已设置：Docker 内部存储" -ForegroundColor Green
            return
        }
        if ($ans -notmatch '^[A-Za-z]:/.+') {
            Write-Host "  ✗ 请输入完整路径，例如 D:/goldcage/data（不能直接用盘符根目录）" -ForegroundColor Yellow
            continue
        }
        $user = $env:USERNAME
        $profileDir = ($env:USERPROFILE -replace '\\', '/')
        if (($ans -like "$profileDir*") -or ($user -and $ans -match "/$([regex]::Escape($user))(/|$)")) {
            Write-Host "  ⚠ 这个路径里含有本机用户名（$user），容器里能看到挂载路径，用户名会因此暴露。" -ForegroundColor Yellow
            $yn = Read-Host "  仍然使用？(y/N)"
            if ($yn -notmatch '^[yY]') { continue }
        }
        try {
            New-Item -ItemType Directory -Force -Path $ans -ErrorAction Stop | Out-Null
        } catch {
            Write-Host "  ✗ 无法创建这个目录，请换一个" -ForegroundColor Yellow
            continue
        }
        Set-EnvValue $Key $ans
        Write-Host "  已设置：$ans" -ForegroundColor Green
        return
    }
}

function Setup-Dirs([bool]$Force) {
    $note = @(
        '说明：Windows 上把用户数据放在真机文件夹，可能出现 SSH 私钥权限报错、Chrome 偶尔变慢；',
        '      放在 Docker 内部存储最稳定（会占用 Docker 虚拟磁盘 1-2 GB）。'
    )
    Ask-Dir 'DATA_DIR' '用户数据目录（Chrome 资料、Claude 登录状态，里面有登录凭证）' '-' $true $Force $note
}

# 浏览器会沿用上次保存的窗口大小，--start-maximized 只在第一次生效，所以打开后自己把窗口最大化。
# 要在页面连上桌面之前就最大化：连上之后再改大小，桌面背景有时不会重画新出来的区域（留黑边）。
# 只认 Chrome / Edge 进程里新出现的可见窗口，不会动到别的程序
function Add-GcWin {
    if ('GcWin' -as [type]) { return }
    Add-Type -TypeDefinition @"
using System; using System.Text; using System.Collections.Generic; using System.Runtime.InteropServices;
public static class GcWin {
    delegate bool EnumProc(IntPtr h, IntPtr l);
    [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr l);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
    [DllImport("user32.dll")] static extern int GetWindowTextLength(IntPtr h);
    [DllImport("user32.dll")] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int n);
    public static IntPtr[] List(uint[] pids) {
        var r = new List<IntPtr>();
        EnumWindows((h, l) => {
            if (!IsWindowVisible(h) || GetWindowTextLength(h) == 0) return true;
            uint pid; GetWindowThreadProcessId(h, out pid);
            if (Array.IndexOf(pids, pid) >= 0) r.Add(h);
            return true;
        }, IntPtr.Zero);
        return r.ToArray();
    }
    public static string Title(IntPtr h) { var sb = new StringBuilder(256); GetWindowText(h, sb, 256); return sb.ToString(); }
}
"@
}

function Get-BrowserWindows {
    $pids = [uint32[]]@(Get-Process chrome, msedge -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
    return @([GcWin]::List($pids))
}

function Open-AppWindow([string]$Browser, [string]$Url, [string]$Title) {
    $before = @()
    try { Add-GcWin; $before = Get-BrowserWindows } catch { }
    Start-Process -FilePath $Browser -ArgumentList "--app=$Url", '--start-maximized'
    try {
        # 每 0.1 秒找一次新窗口；10 秒后还没找到，就按页面标题找（新数据卷第一次启动时标题最多要等 60 秒）
        for ($i = 0; $i -lt 600; $i++) {
            $wins = Get-BrowserWindows
            $hit = $wins | Where-Object { $before -notcontains $_ } | Select-Object -First 1
            if (-not $hit -and $i -ge 100) { $hit = $wins | Where-Object { [GcWin]::Title($_) -eq $Title } | Select-Object -First 1 }
            if ($hit) { [void][GcWin]::ShowWindow($hit, 3); return }
            Start-Sleep -Milliseconds 100
        }
    } catch { }
}

# Chrome 优先，其次 Edge（Windows 10/11 自带）；都没有时返回空
function Get-Browser {
    return @(
        (Join-Path $env:ProgramFiles 'Google\Chrome\Application\chrome.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Google\Chrome\Application\chrome.exe'),
        (Join-Path $env:LOCALAPPDATA 'Google\Chrome\Application\chrome.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'),
        (Join-Path $env:ProgramFiles 'Microsoft\Edge\Application\msedge.exe')
    ) | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
}

# 和 Mac 版一样用独立的应用窗口打开，并且最大化（桌面分辨率跟着窗口走）：优先 Chrome，其次 Edge（Windows 10/11 自带），都没有时用默认浏览器
function Open-Desktop([string]$url) {
    $browser = Get-Browser
    if ($browser) {
        $title = Get-EnvValue 'UI_TITLE'; if (-not $title) { $title = 'Desktop' }
        Open-AppWindow $browser $url $title
    } else { Start-Process $url }
}

# 桌面图标「GoldCage 金丝笼」：第一次启动成功后放一个，双击直接用浏览器的独立窗口打开桌面网页
# （Docker Desktop 开机自启、容器常驻后台，所以不经过脚本）。项目搬家、端口或浏览器变了会自动更新；
# 用户自己删掉后不再放回（.env 里记 DESKTOP_SHORTCUT=1）。
function Update-DesktopShortcut([string]$url) {
    try {
        $browser = Get-Browser
        if (-not $browser) { return }
        $desk = [Environment]::GetFolderPath('Desktop')
        if (-not $desk) { return }
        $lnk = Join-Path $desk 'GoldCage 金丝笼.lnk'
        $arguments = "--app=$url --start-maximized"
        $icon = Join-Path $Root 'docs\assets\favicon.ico'
        if (Test-Path -LiteralPath $icon) { $iconLoc = "$icon,0" } else { $iconLoc = "$browser,0" }
        $ws = New-Object -ComObject WScript.Shell
        $isNew = -not (Test-Path -LiteralPath $lnk)
        if (-not $isNew) {
            $cur = $ws.CreateShortcut($lnk)
            # 即使路径不变，图标文件更新后也要重新保存快捷方式。
            $iconUpdated = [IO.File]::GetLastWriteTimeUtc($icon) -gt [IO.File]::GetLastWriteTimeUtc($lnk)
            if (-not $iconUpdated -and $cur.TargetPath -eq $browser -and $cur.Arguments -eq $arguments -and $cur.IconLocation -eq $iconLoc) { return }
        } elseif (Get-EnvValue 'DESKTOP_SHORTCUT') {
            return
        }
        $s = $ws.CreateShortcut($lnk)
        $s.TargetPath = $browser
        $s.Arguments = $arguments
        $s.WorkingDirectory = Split-Path -Parent $browser
        $s.IconLocation = $iconLoc
        $s.Description = '打开 GoldCage 隔离桌面'
        $s.Save()
        Set-EnvValue 'DESKTOP_SHORTCUT' '1'
        if ($isNew) { Write-Host "已在桌面放了「GoldCage 金丝笼」图标，以后双击它就能直接打开。" -ForegroundColor Green }
    } catch { }
}

function Ensure-Docker {
    docker info *> $null
    if ($LASTEXITCODE -eq 0) { return }
    Write-Host "正在启动 Docker Desktop..."
    $exe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (Test-Path $exe) { Start-Process $exe }
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Seconds 2
        docker info *> $null
        if ($LASTEXITCODE -eq 0) { return }
    }
    Fail "Docker 没有启动成功，请手动打开 Docker Desktop 后重试"
}

# 每台安装独立的主机名和数据卷名：缺失或还是旧版本固定默认值时生成，之后保持不变
function Ensure-Identity {
    $h = Get-EnvValue 'BOX_HOSTNAME'
    if (-not $h -or $h -eq 'debian-desktop') {
        $names = 'alex amy andrew anna ben beth brian carlos chris claire daniel david diana emily emma eric ethan grace hannah henry isaac jack james jason jenny jessica john jordan josh julia kate kevin kyle laura leo linda lucas luke maria mark matt maya megan michael mike nate nick nina noah olivia omar paul peter rachel ryan sam sara sean sophia steve tom tony tyler victor will zoe' -split ' '
        $suf = 'desktop desktop desktop pc pc workstation linux debian dev home office tower' -split ' '
        $h = (Get-Random -InputObject $names) + '-' + (Get-Random -InputObject $suf)
        Set-EnvValue 'BOX_HOSTNAME' $h
        Write-Host "已生成主机名：$h"
    }
    $vol = Get-EnvValue 'DATA_VOLUME'
    if (-not $vol) {
        docker volume inspect claudebox-home *> $null
        if ($LASTEXITCODE -eq 0) { $vol = 'claudebox-home' } else { $vol = 'desktop_config' }
        Set-EnvValue 'DATA_VOLUME' $vol
    }
}

function New-DesktopPassword {
    $bytes = New-Object byte[] 24
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}

function Get-DesktopSettings {
    $user = Get-EnvValue 'DESKTOP_USER'
    if (-not $user) { $user = 'desktop' }
    $password = Get-EnvValue 'DESKTOP_PASSWORD'
    $port = Get-EnvValue 'DESKTOP_PORT'
    if (-not $port) { $port = '3000' }
    if ($port -notmatch '^[1-9][0-9]{0,4}$' -or [int]$port -gt 65535) { Fail 'DESKTOP_PORT 必须在 1 到 65535 之间' }
    $bind = Get-EnvValue 'DESKTOP_BIND'
    if (-not $bind) { $bind = '127.0.0.1' }
    if ($bind -notin '127.0.0.1', '0.0.0.0') { Fail 'DESKTOP_BIND 只能设为 127.0.0.1 或 0.0.0.0' }
    $httpsPort = Get-EnvValue 'DESKTOP_HTTPS_PORT'
    if ($httpsPort -and ($httpsPort -notmatch '^[1-9][0-9]{0,4}$' -or [int]$httpsPort -gt 65535 -or $httpsPort -eq $port)) {
        Fail 'DESKTOP_HTTPS_PORT 必须是 1 到 65535 之间与 DESKTOP_PORT 不同的端口，留空可关闭 HTTPS 端口映射'
    }
    if ($user -cnotmatch '^[A-Za-z0-9._-]+$') { Fail 'DESKTOP_USER 只能使用英文字母、数字和 . _ -' }
    if ($password -and $password -cnotmatch '^[A-Za-z0-9._~-]{16,}$') {
        Fail 'DESKTOP_PASSWORD 至少 16 位，只能使用英文字母、数字和 . _ ~ -，留空可自动生成'
    }
    if (-not $password) {
        $password = New-DesktopPassword
        Set-EnvValue 'DESKTOP_PASSWORD' $password
        if (-not [Console]::IsOutputRedirected) {
            Write-Host "首次生成的桌面密码为 $password（仅显示一次，请勿分享截图）。" -ForegroundColor Yellow
        }
    }
    Write-Host "桌面用户名为 $user，密码保存在 $EnvFile 的 DESKTOP_PASSWORD 中，请勿分享该文件。"
    $image = Get-EnvValue 'DESKTOP_IMAGE'
    if (-not $image) { $image = 'goldcage-desktop:3' }
    # Compose 优先使用进程环境变量。让本次启动和本地检查都使用同一份 .env，
    # 也避免给其他软件设置的同名变量（如 CODE_DIR）把不相干的文件夹挂进桌面。
    foreach ($name in 'DESKTOP_USER', 'DESKTOP_PASSWORD', 'DESKTOP_PORT', 'DESKTOP_BIND', 'DESKTOP_HTTPS_PORT', 'DESKTOP_ALLOWED_ORIGINS', 'DESKTOP_IMAGE',
        'DATA_DIR', 'DATA_VOLUME', 'CODE_DIR', 'SKILLS_DIR', 'DESKTOP_DIR', 'DOWNLOADS_DIR',
        'BOX_HOSTNAME', 'BOX_TZ', 'BOX_SCALE', 'UI_TITLE', 'MEM_LIMIT', 'SELKIES_USE_CSS_SCALING', 'SELKIES_MICROPHONE_ON_START', 'SELKIES_WEBCAM_ON_START') {
        [Environment]::SetEnvironmentVariable($name, $null)
    }
    return @{
        User = $user; Password = $password; Image = $image; Mihomo = Test-MihomoEnabled
        Bind = $bind; Port = $port; HttpsPort = $httpsPort; Url = "http://127.0.0.1:$port"
    }
}

# 只操作当前项目目录里的容器。即使另一个目录用了相同的 Compose 项目名，也不能替换它。
function Get-GoldCageServices([switch]$Legacy) {
    $names = @('net', 'desktop')
    if ($Legacy) {
        $ids = @(docker ps -aq --filter label=com.docker.compose.project=claudebox)
    } else {
        if (Test-MihomoEnabled) { $names += 'mihomo' }
        $ids = @(docker compose ps --all --quiet @names)
    }
    if ($LASTEXITCODE -ne 0) { Fail '无法查询 GoldCage 容器，请检查 Docker 和 Compose 配置' }
    $services = @{}
    if ($ids.Count -eq 0) { return $services }
    $details = docker inspect @ids
    if ($LASTEXITCODE -ne 0) { Fail '读取容器状态失败，请检查 Docker 后重试' }
    try { $containers = $details | ConvertFrom-Json -ErrorAction Stop }
    catch { Fail '无法解析 Docker 返回的容器状态' }
    foreach ($item in $containers) {
        $labels = $item.Config.Labels
        $service = $labels.'com.docker.compose.service'
        if ($service -notin $names -or $labels.'com.docker.compose.oneoff' -eq 'True') { continue }
        $directory = ([string]$labels.'com.docker.compose.project.working_dir').Replace('\', '/').TrimEnd('/')
        if ($directory -ne $Root.Replace('\', '/').TrimEnd('/')) {
            if ($Legacy) { continue }
            Fail "检测到其他目录的同名项目（$directory），请先在原目录停止并移除容器，保留数据卷。"
        }
        if ($services.ContainsKey($service)) { Fail "发现多份 $service 容器，请先检查 docker compose ps -a" }
        $services[$service] = $item
    }
    return $services
}

function Test-DesktopBindings($Net, $Settings) {
    $expected = @{ '3000/tcp' = $Settings.Port; '3001/tcp' = $Settings.HttpsPort }
    foreach ($target in $expected.Keys) {
        $bindings = $Net.NetworkSettings.Ports.$target
        if (-not $expected[$target]) {
            if ($bindings) { return $false } # 关闭 HTTPS 时不能保留旧映射
            continue
        }
        if (-not $bindings -or @($bindings).Count -ne 1 -or
            $bindings[0].HostIp -ne $Settings.Bind -or $bindings[0].HostPort -ne $expected[$target]) { return $false }
    }
    return $true
}

function Test-LocalPort([int]$Port) {
    $client = New-Object Net.Sockets.TcpClient
    try { return ($client.ConnectAsync('127.0.0.1', $Port).Wait(1000) -and $client.Connected) }
    catch { return $false }
    finally { $client.Dispose() }
}

function Assert-DesktopPortsAvailable($Services, $Legacy, $Settings) {
    # Get-GoldCageServices 已核对项目目录。切换监听地址或交换端口时，旧容器仍会占用这些端口。
    $owned = foreach ($net in $Services.net, $Legacy.net) {
        if ($net.State.Status -ne 'running') { continue }
        foreach ($target in '3000/tcp', '3001/tcp') {
            foreach ($binding in $net.NetworkSettings.Ports.$target) {
                if ($binding.HostIp -in '127.0.0.1', '0.0.0.0') { $binding.HostPort }
            }
        }
    }
    foreach ($port in $Settings.Port, $Settings.HttpsPort) {
        if ($port -and $port -notin $owned -and (Test-LocalPort $port)) {
            Fail "端口 $port 已被其他程序占用，请先释放端口或修改 .env 中的 DESKTOP_PORT 或 DESKTOP_HTTPS_PORT。"
        }
    }
}

function Get-DesktopChallenge([string]$Url) {
    # 本机请求不携带凭据，不使用系统代理，不跟随重定向。
    $request = [Net.HttpWebRequest]::Create($Url)
    $request.Proxy = $null
    $request.AllowAutoRedirect = $false
    $request.Timeout = 2000
    $response = $null
    try { $response = $request.GetResponse() }
    catch [Net.WebException] { $response = $_.Exception.Response }
    try {
        if (-not $response) { return 'starting' }
        if ([int]$response.StatusCode -eq 401 -and $response.Headers['WWW-Authenticate'] -match '^\s*Basic\b') { return 'protected' }
        if ([int]$response.StatusCode -lt 400) { return 'open' }
        return 'starting'
    } finally { if ($response) { $response.Dispose() } }
}

function Get-DesktopStatus($Services, $Settings) {
    $net = $Services.net
    $desktop = $Services.desktop
    $required = @($net, $desktop)
    if ($Settings.Mihomo) { $required += $Services.mihomo }
    foreach ($item in $required) {
        if ($item.State.Status -ne 'running' -or $item.State.Health.Status -ne 'healthy') { return 'starting' }
    }
    if ($desktop.Config.Image -cne $Settings.Image) { return 'image' }
    if (-not (Test-DesktopBindings $net $Settings)) { return 'binding' }
    if ($desktop.HostConfig.NetworkMode -notin "container:$($net.Id)", "container:$($net.Name.TrimStart('/'))") { return 'binding' }
    if ($desktop.Config.Env -cnotcontains "CUSTOM_USER=$($Settings.User)" -or
        $desktop.Config.Env -cnotcontains "PASSWORD=$($Settings.Password)") { return 'credentials' }
    $challenge = Get-DesktopChallenge $Settings.Url
    if ($challenge -ne 'protected') { return $challenge }
    # 只在已确认归属的容器内部认证。口令经标准输入交给 curl，不出现在命令行。
    $config = 'user = "{0}:{1}"' -f $Settings.User, $Settings.Password
    $status = $config | docker exec -i $desktop.Id curl -q --config - --noproxy '*' -s -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:3000/ 2>$null
    if ($LASTEXITCODE -eq 0 -and $status -eq '200') { return 'ready' }
    return 'starting'
}

function Wait-Desktop($Settings, [int]$TimeoutSeconds = 300) {
    Write-Host '等待桌面和登录验证就绪...'
    $watch = [Diagnostics.Stopwatch]::StartNew()
    $told = $false
    while ($watch.Elapsed.TotalSeconds -lt $TimeoutSeconds) {
        switch (Get-DesktopStatus (Get-GoldCageServices) $Settings) {
            'ready' { return }
            'image' { Fail '桌面镜像与 DESKTOP_IMAGE 设置不符，请检查 Compose 覆盖文件。' }
            'open' { Fail '桌面未要求登录，已拒绝打开。请停止容器，检查认证配置并重新构建。' }
            'binding' { Fail '容器的网络或端口映射与配置不符，请检查 DESKTOP_BIND、DESKTOP_PORT、DESKTOP_HTTPS_PORT 和 Compose 覆盖文件。' }
            'credentials' { Fail '容器中的登录配置与 .env 不一致，请检查 Compose 覆盖文件。' }
        }
        if (-not $told -and $watch.Elapsed.TotalSeconds -gt 30) {
            Write-Host '首次安装 Claude Code 可能需要几分钟。' -ForegroundColor DarkGray
            $told = $true
        }
        Start-Sleep -Seconds 2
    }
    $names = if ($Settings.Mihomo) { 'net desktop mihomo' } else { 'net desktop' }
    Fail "桌面启动或认证超时。请用 docker compose ps 和 docker compose logs --tail 80 $names 查看状态。"
}

# 桌面共用网关的网络。网关单独重启过（如异常退出后被 Docker 拉起），桌面仍连着失效的旧网络，compose up 不会处理。
function Test-NetworkDetached($Services) {
    $net = $Services.net; $desktop = $Services.desktop
    if ($null -eq $net -or $null -eq $desktop -or $net.State.Status -ne 'running' -or $desktop.State.Status -ne 'running') { return $false }
    # PowerShell 5.1 解析为字符串，7 解析为日期，统一成日期再比较
    $culture = [Globalization.CultureInfo]::InvariantCulture
    $started = foreach ($item in $net, $desktop) {
        $value = $item.State.StartedAt
        if ($value -is [datetime]) { $value.ToUniversalTime() }
        elseif ("$value".Length -ge 19) { [datetime]::ParseExact("$value".Substring(0, 19), 'yyyy-MM-ddTHH:mm:ss', $culture) }
        else { return $false }
    }
    return ($started[0] - $started[1]).TotalSeconds -ge 1
}

function Get-ComposeFiles([string]$Image) {
    # 无网络的短命容器不依赖 net 服务，首次启动也能检测。test 返回 1 代表目录不存在。
    docker run --rm --network none --entrypoint test $Image -d /sys/devices/virtual/dmi/id
    $result = $LASTEXITCODE
    if ($result -notin 0, 1) { Fail "无法检测 DMI 目录（Docker 退出码 $result），已取消启动。" }
    if ($result -eq 1) { return } # 让 Compose 自行发现用户的覆盖文件
    '-f'; 'compose.yaml'
    foreach ($file in 'compose.override.yaml', 'compose.override.yml', 'docker-compose.override.yml', 'docker-compose.override.yaml') {
        if (Test-Path -LiteralPath (Join-Path $Root $file) -PathType Leaf) { '-f'; $file; break }
    }
    '-f'; 'compose.dmi.yaml'
}

# ---------- 启动 ----------
function Start-Box($Settings, [bool]$Rebuild, $Legacy) {
    Setup-Dirs $false
    $d = Get-EnvValue 'DATA_DIR'
    Write-Host ""
    if ($d) { Write-Host "数据目录：$d" } else { Write-Host "数据目录：（Docker 内部存储）" }

    $vol = Get-EnvValue 'DATA_VOLUME'
    if (-not $d) {
        docker volume create $vol *> $null
        if ($LASTEXITCODE -ne 0) { Fail '创建数据卷失败，请检查 Docker 存储和 DATA_VOLUME' }
    }
    if ($Rebuild) {
        Write-Host '正在更新网关和桌面镜像...' -ForegroundColor Yellow
        docker compose pull --ignore-buildable
        if ($LASTEXITCODE -ne 0) { Fail '网关镜像拉取失败，原有容器未更改。' }
        docker compose build --pull
        if ($LASTEXITCODE -ne 0) { Fail '桌面镜像构建失败，原有容器未更改。' }
    }
    # 平时直接用本机已有的镜像启动，不检查更新（更新镜像请双击 windows\rebuild.bat）；只有第一次没有镜像时才构建
    $img = $Settings.Image
    docker image inspect $img *> $null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "第一次运行要下载并构建桌面镜像（约占 13 GB 磁盘），通常需要 10–30 分钟，网速慢时更久，请不要关闭这个窗口。" -ForegroundColor Yellow
        docker compose build
        if ($LASTEXITCODE -ne 0) { Fail "镜像构建失败，请根据上面的报错排查，或附上这段输出到项目 Issue 反馈" }
    }

    $files = @(Get-ComposeFiles $img)

    # 项目改名前（ClaudeBox）的旧容器属于 compose 项目 claudebox：先移除，否则会抢同一个端口（数据卷保留）
    if ($Legacy.Count) {
        docker compose -p claudebox down
        if ($LASTEXITCODE -ne 0) { Fail '无法移除本目录的旧版 ClaudeBox 容器，已取消启动。' }
    }

    docker compose @files up -d
    if ($LASTEXITCODE -ne 0) { Fail "启动失败，请检查端口 $($Settings.Port) 是否被占用，以及上面的 Docker 报错。" }
    if (Test-NetworkDetached (Get-GoldCageServices)) {
        Write-Host '网关单独重启过，正在重启桌面以恢复网络...' -ForegroundColor Yellow
        docker compose @files restart desktop
        if ($LASTEXITCODE -ne 0) { Fail '桌面重启失败，请查看上面的 Docker 报错。' }
    }

    Wait-Desktop $Settings
    $url = $Settings.Url
    Open-Desktop $url
    Write-Host "GoldCage 已启动：$url（建议用 Chrome 或 Edge 打开，剪贴板才能双向使用）" -ForegroundColor Green
    Update-DesktopShortcut $url
    Start-Sleep -Seconds 5
}

# 从 Windows 这一侧试一次代理：本机代理用 127.0.0.1，局域网代理用填写的地址
function Test-Proxy([string]$ProxyHost, [int]$Port) {
    $h = $ProxyHost
    if ($h -eq 'host.docker.internal') { $h = '127.0.0.1' }
    $curl = Join-Path $env:SystemRoot 'System32\curl.exe'
    if (Test-Path -LiteralPath $curl) {
        $code = & $curl -s -o NUL -m 8 -w '%{http_code}' --socks5-hostname "${h}:$Port" 'https://www.gstatic.com/generate_204' 2>$null
        return ($code -eq '204')
    }
    $c = New-Object Net.Sockets.TcpClient
    try { return ($c.ConnectAsync($h, $Port).Wait(3000) -and $c.Connected) } catch { return $false } finally { $c.Close() }
}

function Invoke-ExistingBox([string]$Operation) {
    # 旧版 .env 还没有密码。仅在查询、停止和 exec 时给 Compose 一个进程内占位值，不创建容器。
    if (-not (Test-Path -LiteralPath $EnvFile)) { Fail '找不到 .env，请先运行 start.bat。' }
    $native = Test-WindowsMihomoEnabled
    if ($native -and $Operation -eq 'check') { Invoke-WindowsMihomo status }
    if (-not (Get-EnvValue 'DESKTOP_PASSWORD')) { $env:DESKTOP_PASSWORD = New-DesktopPassword }
    if (-not (Get-EnvValue 'BOX_HOSTNAME')) { $env:BOX_HOSTNAME = 'desktop' }
    if ($native -and $Operation -eq 'stop') {
        # Docker 没有运行时也要能停掉宿主机上的 Mihomo
        docker info *> $null
        if ($LASTEXITCODE -ne 0) {
            Invoke-WindowsMihomo stop
            Fail '已停止 Mihomo。Docker 没有运行，无法确认桌面容器的状态。'
        }
    }
    $services = Get-GoldCageServices
    if ($Operation -eq 'stop') {
        docker compose stop
        if ($LASTEXITCODE -ne 0) { Fail '停止 GoldCage 失败，请查看上面的 Docker 报错。' }
        if ($native) { Invoke-WindowsMihomo stop }
        Write-Host 'GoldCage 已停止（登录状态和设置会保留）。'
        return
    }
    if ($services.desktop.State.Status -ne 'running') { Fail '桌面未运行，请先运行 start.bat。' }
    if ($Operation -eq 'update') {
        docker compose exec -u root desktop /usr/local/bin/box-update
        if ($LASTEXITCODE -ne 0) { Fail '应用更新失败，请查看上面的错误信息。' }
    } else {
        Write-Host '############ 容器内看到的信息 ############'
        docker compose exec -u root desktop /usr/local/bin/box-check
        if ($LASTEXITCODE -ne 0) { Fail '容器自检失败，请查看上面的错误信息。' }
        Write-Host '############ 真机信息（仅显示在你屏幕上，用于对比） ############'
        Get-CimInstance Win32_BIOS | Format-List SerialNumber
        Get-CimInstance Win32_ComputerSystemProduct | Format-List Name,UUID
        Get-NetAdapter | Format-Table Name,MacAddress -AutoSize
    }
}

function Initialize-SingBoxConfig {
    $native = Test-WindowsMihomoEnabled
    $SingBox = Get-ComposeValue 'SINGBOX_CONFIG'
    if (-not $SingBox) { $SingBox = 'proxy/sing-box.json' }
    if (-not [IO.Path]::IsPathRooted($SingBox)) { $SingBox = Join-Path $Root $SingBox }
    if (Test-Path -LiteralPath $SingBox -PathType Leaf) { return }
    if (Test-Path -LiteralPath $SingBox) { Fail 'SINGBOX_CONFIG 必须指向配置文件，不能是目录。' }

    if (Test-MihomoEnabled) {
        # 内置网关由 Docker 网络解析。保留用户的构建代理设置，不探测宿主机端口。
        $template = Join-Path $Root 'proxy/sing-box.mihomo.json.example'
        try { [IO.File]::Copy($template, $SingBox, $false) }
        catch { Fail "无法创建内置 Mihomo 配置，请检查配置模板和 SINGBOX_CONFIG 目标路径：$SingBox" }
        return
    }
    $SingBoxExample = Join-Path $Root 'proxy/sing-box.json.example'
    if (-not (Test-Path -LiteralPath $SingBoxExample -PathType Leaf)) { Fail '找不到 sing-box 配置模板。' }
    if ($native) {
        $json = [IO.File]::ReadAllText($SingBoxExample)
        $portField = [regex]'("server"\s*:\s*"host\.docker\.internal"\s*,\s*"server_port"\s*:\s*)[0-9]+'
        if (-not $portField.IsMatch($json)) { Fail 'sing-box 配置模板中缺少宿主机代理端口。' }
        $bytes = [Text.Encoding]::UTF8.GetBytes($portField.Replace($json, '${1}17890', 1))
        try {
            $stream = [IO.File]::Open($SingBox, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
            try { $stream.Write($bytes, 0, $bytes.Length) } finally { $stream.Dispose() }
        } catch { Fail "无法创建 Windows 版 Mihomo 配置，请检查 SINGBOX_CONFIG 目标路径：$SingBox" }
        return
    }
    Write-Host ""
    Write-Host "【首次配置：上游代理】" -ForegroundColor Cyan
    Write-Host "  容器的全部流量会经 sing-box 透明网关转发到这个代理，它要同时支持 SOCKS5 和 HTTP（混合端口）。"
    Write-Host "  代理软件装在这台电脑上：只填端口，例如 7890"
    Write-Host "  代理在局域网另一台电脑上：填 IP:端口，例如 192.168.1.10:7890（那台电脑的代理要开启「允许局域网连接」）"
    while ($true) {
        $raw = Read-Host "  请输入代理（直接回车默认 7890）"
        if ($null -eq $raw) { Fail "没有读到输入，请双击 windows\start.bat 运行" }
        $ans = $raw.Trim() -replace '^[A-Za-z0-9]+://', '' -replace '/+$', ''
        if ($ans -eq '') { $ans = '7890' }
        if ($ans -match '^([0-9]{1,5})$') { $proxyHost = 'host.docker.internal'; $port = [int]$Matches[1] }
        elseif ($ans -match '^([A-Za-z0-9.\-]+):([0-9]{1,5})$') { $proxyHost = $Matches[1]; $port = [int]$Matches[2] }
        else { Write-Host "  ✗ 格式不对：只填端口（7890），或者填 IP:端口（192.168.1.10:7890）" -ForegroundColor Yellow; continue }
        if ($port -lt 1 -or $port -gt 65535) { Write-Host "  ✗ 端口要在 1 到 65535 之间" -ForegroundColor Yellow; continue }
        # 容器里的 127.0.0.1 是容器自己，本机代理要经 host.docker.internal 访问
        if ($proxyHost -in 'localhost', '127.0.0.1') { $proxyHost = 'host.docker.internal' }
        Write-Host "  正在测试代理..." -NoNewline
        if (Test-Proxy $proxyHost $port) { Write-Host " 可以连通" -ForegroundColor Green; break }
        Write-Host " 连不通" -ForegroundColor Yellow
        $yn = Read-Host "  请确认代理软件开着、端口没填错。直接回车重新填写，输入 y 仍然使用这个地址"
        if ($null -eq $yn) { Fail "没有读到输入，请双击 windows\start.bat 运行" }
        if ($yn -match '^[yY]') { break }
    }
    $json = [IO.File]::ReadAllText($SingBoxExample)
    $json = $json -replace '"server": "host\.docker\.internal"', ('"server": "' + $proxyHost + '"')
    $json = $json -replace '"server_port": [0-9]+', ('"server_port": ' + $port)
    [IO.File]::WriteAllText($SingBox, $json, (New-Object Text.UTF8Encoding($false)))
    if (Test-Path -LiteralPath $EnvFile) { Set-EnvValue 'PROXY_URL' "http://${proxyHost}:$port" }
    if ($proxyHost -eq 'host.docker.internal') { $shown = "本机端口 $port" } else { $shown = "${proxyHost}:$port" }
    Write-Host "  已写入上游代理：$shown" -ForegroundColor Green
}

# 允许测试通过点引用加载函数，避免初始化宿主机或连接 Docker。
if ($MyInvocation.InvocationName -eq '.') { return }
$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
# start.bat 使用 UTF-8 代码页。PowerShell 5.1 会给管道输入加 BOM，容器内的 curl 会因此无法识别登录配置。
[Console]::InputEncoding = New-Object Text.UTF8Encoding($false)
$Root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $Root -ErrorAction Stop
$EnvFile = Join-Path $Root '.env'
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail '未找到 Docker，请安装 Docker Desktop。' }
if ($Action -in 'stop', 'update', 'check') {
    Invoke-ExistingBox $Action
    exit 0
}

# 首次使用（例如刚克隆开源仓库）：从 .example 模板生成本机配置，并询问上游代理
$Example = Join-Path $Root '.env.example'
if (-not (Test-Path -LiteralPath $EnvFile) -and (Test-Path -LiteralPath $Example)) {
    Copy-Item -LiteralPath $Example -Destination $EnvFile
    # 模板按 Mac Retina 屏默认 2 倍缩放；Windows 按系统显示缩放选：200% 及以上用 2，其余用 1
    $dpi = (Get-ItemProperty 'HKCU:\Control Panel\Desktop\WindowMetrics' -Name AppliedDPI -ErrorAction SilentlyContinue).AppliedDPI
    if (-not $dpi) { $dpi = 96 }
    if ($dpi -ge 192) { Set-EnvValue 'BOX_SCALE' '2' } else { Set-EnvValue 'BOX_SCALE' '1' }
}
if (-not (Test-Path -LiteralPath $EnvFile)) { Fail "找不到 .env 配置文件，也没有 .env.example 模板，请确认项目文件完整" }
Initialize-SingBoxConfig

if ($Action -eq 'config') {
    Setup-Dirs $true
    Write-Host ""
    Write-Host "提示：数据目录改了以后，之前的登录状态不会自动搬过去，需要重新登录（或者自己把旧目录里的文件拷过去）。"
    $yn = Read-Host "现在重启 GoldCage 让新目录生效？(Y/n)"
    if ($yn -match '^[nN]') { exit 0 }
}
$settings = Get-DesktopSettings
Protect-EnvFile
Ensure-Docker
Ensure-Identity
$services = Get-GoldCageServices
if (Test-WindowsMihomoEnabled) { Invoke-WindowsMihomo start }
if ($Action -eq 'start') {
    $state = Get-DesktopStatus $services $settings
    if ($state -eq 'ready') {
        Write-Host "GoldCage 已在运行，正在打开桌面...（改过 .env 的话，先运行 stop.bat 再启动才会生效）"
        Open-Desktop $settings.Url
        Update-DesktopShortcut $settings.Url
        exit 0
    }
    if ($state -in 'image', 'credentials', 'open') {
        Write-Host '发现旧版或登录配置已变更的桌面，正在更新容器，原有用户数据保留。' -ForegroundColor Yellow
    }
}
$legacy = Get-GoldCageServices -Legacy
Assert-DesktopPortsAvailable $services $legacy $settings
# up 会应用目录、口令等变更，无需先 down 删除正常运行的容器。
Start-Box $settings ($Action -eq 'rebuild') $legacy
