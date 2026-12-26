# powershell -NoProfile -ExecutionPolicy Bypass -File windows/test-goldcage.ps1
# 只使用临时配置和模拟的 Docker、HTTP 返回值，不连接服务或启动浏览器。
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'goldcage.ps1')

function Assert-Condition($Value, $Message) {
    if (-not $Value) { throw $Message }
}
function Fail($Message) { throw $Message }
function Assert-Failure([scriptblock]$Operation, $Pattern) {
    try { & $Operation 6>$null | Out-Null }
    catch {
        if ($_.Exception.Message -match $Pattern) { return }
        throw
    }
    throw "没有按预期返回错误（$Pattern）"
}
function Setup-Dirs {}
function Read-Host { throw '不应该询问宿主机代理' }
function Test-Proxy { throw '不应该探测宿主机代理' }
function python {
    Assert-Condition ($args.Count -eq 3 -and $args[0] -eq '-B' -and $args[1] -eq (Join-Path $Root 'mihomo/native.py')) '原生 Mihomo 命令参数不符'
    if ($args[2] -eq 'stop' -and $script:dockerRunning) { Assert-Condition $script:stopped '应先停止 Docker 再停止原生网关' }
    $script:nativeCalls += $args[2]
    $script:LASTEXITCODE = $script:nativeExit
}
function Get-DesktopChallenge($Url) {
    Assert-Condition ($Url -eq 'http://127.0.0.1:3000') '本机探测必须使用回环地址'
    return $script:challenge
}
function Test-LocalPort($Port) { return $Port -in $script:busyPorts }
function docker {
    $command = $args -join ' '
    $script:LASTEXITCODE = 0
    if ($script:settings.Password -and $command.Contains($script:settings.Password)) { throw '密码出现在命令行' }
    switch -Wildcard ($command) {
        'run --rm --network none --entrypoint test *' { $script:LASTEXITCODE = $script:dmiExit }
        'compose ps --all --quiet net desktop' { 'net-id'; 'desktop-id' }
        'compose ps --all --quiet net desktop mihomo' { 'net-id'; 'desktop-id'; 'mihomo-id' }
        'inspect net-id desktop-id' { ($script:containers | ConvertTo-Json -Depth 10) -split [Environment]::NewLine }
        'inspect net-id desktop-id mihomo-id' { (($script:containers + $script:mihomo) | ConvertTo-Json -Depth 10) -split [Environment]::NewLine }
        'exec -i desktop-id curl -q --config - *' {
            Assert-Condition (($input | Out-String).Contains($script:settings.Password)) '未通过标准输入传入密码'
            return $script:statusCode
        }
        'info' { if (-not $script:dockerRunning) { $script:LASTEXITCODE = 1 } }
        'volume create *' {}
        'compose pull --ignore-buildable' { $script:LASTEXITCODE = 1 }
        'compose stop' { $script:stopped = $true }
        'compose exec -u root desktop /usr/local/bin/box-update' { $script:LASTEXITCODE = 1 }
        'compose exec -u root desktop /usr/local/bin/box-check' { $script:LASTEXITCODE = 1 }
        default { throw "未预期的 Docker 调用 $command" }
    }
}

$dockerRunning = $true
$Root = Join-Path ([IO.Path]::GetTempPath()) ([IO.Path]::GetRandomFileName())
$EnvFile = Join-Path $Root '.env'
$override = Join-Path $Root 'compose.override.yaml'
$proxyDir = Join-Path $Root 'proxy'
$proxyTemplate = Join-Path $proxyDir 'sing-box.mihomo.json.example'
$hostTemplate = Join-Path $proxyDir 'sing-box.json.example'
$defaultConfig = Join-Path $proxyDir 'sing-box.json'
$customConfig = Join-Path $Root 'other gateway.json'
$saved = @{}
foreach ($key in 'DESKTOP_USER','DESKTOP_PASSWORD','DESKTOP_PORT','DESKTOP_BIND','DESKTOP_HTTPS_PORT','DESKTOP_ALLOWED_ORIGINS','DESKTOP_IMAGE','BOX_HOSTNAME','COMPOSE_PROFILES','SINGBOX_CONFIG','MIHOMO_WINDOWS','CODE_DIR') {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key)
}
New-Item -ItemType Directory -Path $Root | Out-Null
try {
    $env:COMPOSE_PROFILES = $null
    $env:SINGBOX_CONFIG = $null
    $env:MIHOMO_WINDOWS = $null
    [IO.File]::WriteAllLines($EnvFile, @('DESKTOP_USER=desktop', 'DESKTOP_PASSWORD=', 'DATA_VOLUME=sample'))
    [IO.File]::WriteAllText($override, 'user override')
    $env:CODE_DIR = 'C:/other-tool'
    $settings = Get-DesktopSettings 6>$null
    Assert-Condition (-not $env:CODE_DIR) '同名环境变量不能覆盖 .env 中的共享目录'
    Protect-EnvFile
    $rules = (Get-Acl -LiteralPath $EnvFile).Access
    Assert-Condition ($rules.Count -eq 3 -and -not ($rules | Where-Object IsInherited)) '.env 应只允许当前用户、系统和管理员访问'
    Assert-Condition ($settings.Password -cmatch '^[0-9a-f]{48}$') '自动生成密码格式错误'
    Assert-Condition ((Get-DesktopSettings 6>$null).Password -ceq $settings.Password) '重启改变了密码'
    Set-EnvValue DESKTOP_PASSWORD short
    Assert-Failure { Get-DesktopSettings } 'DESKTOP_PASSWORD'
    Set-EnvValue DESKTOP_PASSWORD $settings.Password
    Assert-Condition ($settings.Bind -eq '127.0.0.1' -and -not $settings.HttpsPort) '默认应仅提供本机 HTTP'
    Set-EnvValue DESKTOP_BIND '192.168.1.1'
    Assert-Failure { Get-DesktopSettings } 'DESKTOP_BIND'
    Set-EnvValue DESKTOP_BIND '0.0.0.0'
    foreach ($badPort in '3000', '0', '65536', 'abc') {
        Set-EnvValue DESKTOP_HTTPS_PORT $badPort
        Assert-Failure { Get-DesktopSettings } 'DESKTOP_HTTPS_PORT'
    }
    Set-EnvValue DESKTOP_HTTPS_PORT '3443'
    $lan = Get-DesktopSettings 6>$null
    Assert-Condition ($lan.Bind -eq '0.0.0.0' -and $lan.HttpsPort -eq '3443') '没有读取局域网配置'
    Assert-Condition ($lan.Url -eq 'http://127.0.0.1:3000') '本机浏览器仍应访问回环地址'
    Set-EnvValue DESKTOP_HTTPS_PORT ''
    Set-EnvValue DESKTOP_BIND ''
    $dmiExit = 0
    Assert-Condition (((Get-ComposeFiles $settings.Image) -join ' ') -eq '-f compose.yaml -f compose.override.yaml -f compose.dmi.yaml') '覆盖文件加载顺序错误'
    $dmiExit = 1
    Assert-Condition (@(Get-ComposeFiles $settings.Image).Count -eq 0) '没有 DMI 时应沿用 Compose 默认加载'
    $dmiExit = 125
    Assert-Failure { Get-ComposeFiles $settings.Image } 'DMI'
    Assert-Condition ([IO.File]::ReadAllText($override) -eq 'user override') '覆盖文件被更改'

    $containers = foreach ($service in 'net', 'desktop') {
        @{
            Id = "$service-id"; Name = "/$service"
            State = @{ Status = 'running'; Health = @{ Status = 'healthy' } }
            Config = @{
                Labels = @{ 'com.docker.compose.project.working_dir' = $Root; 'com.docker.compose.service' = $service }
                Image = 'goldcage-desktop:3'
                Env = @('CUSTOM_USER=desktop', "PASSWORD=$($settings.Password)")
            }
            HostConfig = @{ NetworkMode = 'container:net-id' }
            NetworkSettings = @{ Ports = @{ '3000/tcp' = @(@{ HostIp = '127.0.0.1'; HostPort = '3000' }) } }
        }
    }
    $challenge = 'protected'
    $statusCode = '200'
    $services = Get-GoldCageServices
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'ready') '受保护的桌面应该可用'
    Assert-Condition (-not (Test-NetworkDetached $services)) '没有启动时间时不应判定为断网'
    $containers[0].State.StartedAt = '2026-01-01T00:00:01.123456789Z'
    $containers[1].State.StartedAt = '2026-01-01T00:00:09.1Z'
    Assert-Condition (-not (Test-NetworkDetached (Get-GoldCageServices))) '正常启动顺序不应判定为断网'
    $containers[0].State.StartedAt = '2026-01-01T00:05:00Z'
    Assert-Condition (Test-NetworkDetached (Get-GoldCageServices)) '网关单独重启后应判定为断网'
    Set-EnvValue COMPOSE_PROFILES 'other,mihomo'
    Set-EnvValue PROXY_URL 'http://example.invalid:1234'
    New-Item -ItemType Directory -Path $proxyDir | Out-Null
    [IO.File]::WriteAllText($proxyTemplate, '{"server":"mihomo"}')
    Set-EnvValue SINGBOX_CONFIG './other gateway.json'
    Initialize-SingBoxConfig
    Assert-Condition ([IO.File]::ReadAllText($customConfig) -eq '{"server":"mihomo"}') '未在自定义路径生成内置代理配置'
    Assert-Condition (-not (Test-Path -LiteralPath $defaultConfig)) '误写默认代理配置'
    [IO.File]::WriteAllText($customConfig, 'original')
    Set-EnvValue SINGBOX_CONFIG $customConfig
    Initialize-SingBoxConfig
    Assert-Condition ([IO.File]::ReadAllText($customConfig) -eq 'original') '不应覆盖已有代理配置'
    Set-EnvValue SINGBOX_CONFIG ''
    Initialize-SingBoxConfig
    Assert-Condition ([IO.File]::ReadAllText($defaultConfig) -eq '{"server":"mihomo"}') '未使用内置网关默认模板'
    Assert-Condition ((Get-EnvValue PROXY_URL) -eq 'http://example.invalid:1234') '误改镜像构建代理'
    $builtIn = Get-DesktopSettings 6>$null
    Assert-Condition ((Get-DesktopStatus $services $builtIn) -eq 'starting') '缺少 Mihomo 容器时不能快速启动'
    $mihomo = @{
        State = @{ Status = 'running'; Health = @{ Status = 'healthy' } }
        Config = @{ Labels = @{ 'com.docker.compose.project.working_dir' = $Root; 'com.docker.compose.service' = 'mihomo' } }
    }
    $withGateway = Get-GoldCageServices
    Assert-Condition ((Get-DesktopStatus $withGateway $builtIn) -eq 'ready') '内置网关已就绪仍无法进入桌面'
    $withGateway.mihomo.State.Health.Status = 'unhealthy'
    Assert-Condition ((Get-DesktopStatus $withGateway $builtIn) -eq 'starting') '内置网关异常时不能快速启动'
    Set-EnvValue MIHOMO_WINDOWS '1'
    Assert-Failure { Initialize-SingBoxConfig } '不能同时启用'
    Assert-Failure { Invoke-ExistingBox stop } '不能同时启用'
    Set-EnvValue COMPOSE_PROFILES 'not-mihomo'
    Assert-Condition (-not (Test-MihomoEnabled)) 'profile 名称必须精确匹配'
    Set-EnvValue COMPOSE_PROFILES ''
    Initialize-SingBoxConfig
    Assert-Condition ([IO.File]::ReadAllText($defaultConfig) -eq '{"server":"mihomo"}') 'Windows 网关不应改写已有配置'
    Remove-Item -LiteralPath $defaultConfig
    $example = '{"dns":{"server_port":53},"outbounds":[{"server": "host.docker.internal", "server_port": 7890}]}'
    [IO.File]::WriteAllText($hostTemplate, $example)
    Initialize-SingBoxConfig
    Assert-Condition ([IO.File]::ReadAllText($defaultConfig) -eq $example.Replace('7890', '17890')) 'Windows 网关仅应替换宿主机出站端口'
    Assert-Condition ((Get-EnvValue PROXY_URL) -eq 'http://example.invalid:1234') 'Windows 网关不应更改构建代理'
    $nativeCalls = @()
    $nativeExit = 0
    Invoke-WindowsMihomo start
    Assert-Failure { Invoke-ExistingBox check } '容器自检失败'
    $stopped = $false
    Invoke-ExistingBox stop 6>$null
    Assert-Condition (($nativeCalls -join ',') -eq 'start,status,stop') 'Windows 网关控制调用顺序异常'
    $dockerRunning = $false
    Assert-Failure { Invoke-ExistingBox stop } 'Docker 没有运行'
    Assert-Condition ($nativeCalls[-1] -eq 'stop' -and $nativeCalls.Count -eq 4) 'Docker 没有运行时也应停止原生网关'
    $dockerRunning = $true
    $nativeExit = 1
    Assert-Failure { Invoke-WindowsMihomo start } 'Mihomo 执行 start 失败'
    Set-EnvValue MIHOMO_WINDOWS '0'
    $stopped = $false
    # 旧 HTTP 端口是本项目所有，切换监听地址无需释放。新 HTTPS 端口被第三方占用仍须拒绝。
    $busyPorts = @('3000')
    Assert-DesktopPortsAvailable $services @{} $lan
    Assert-DesktopPortsAvailable @{} $services $lan
    Assert-Failure { Assert-DesktopPortsAvailable @{} @{} $lan } '3000'
    $busyPorts = @('3000', '3443')
    Assert-Failure { Assert-DesktopPortsAvailable $services @{} $lan } '3443'
    $ports = $services.net.NetworkSettings.Ports
    $ports.'3000/tcp'[0].HostIp = '0.0.0.0'
    Assert-Condition ((Get-DesktopStatus $services $lan) -eq 'binding') '缺少 HTTPS 映射'
    $ports | Add-Member -NotePropertyName '3001/tcp' -NotePropertyValue @(@{ HostIp = '127.0.0.1'; HostPort = '3443' })
    Assert-Condition ((Get-DesktopStatus $services $lan) -eq 'binding') 'HTTPS 监听地址不匹配'
    $ports.'3001/tcp'[0].HostIp = '0.0.0.0'
    $ports.'3001/tcp'[0].HostPort = '3444'
    Assert-Condition ((Get-DesktopStatus $services $lan) -eq 'binding') 'HTTPS 端口不匹配'
    $ports.'3001/tcp'[0].HostPort = '3443'
    Assert-Condition ((Get-DesktopStatus $services $lan) -eq 'ready') '局域网双端口应通过检查'
    Assert-DesktopPortsAvailable $services @{} $lan
    Assert-DesktopPortsAvailable $services @{} $settings
    $ports.'3000/tcp'[0].HostIp = '127.0.0.1'
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'binding') '关闭 HTTPS 时仍暴露了旧端口'
    $services = Get-GoldCageServices
    Assert-Condition ((Get-DesktopStatus @{} $settings) -eq 'starting') '仅有端口响应不能认为桌面已运行'
    $services.desktop.State.Health.Status = 'starting'
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'starting') '桌面未就绪时不能打开'
    $services.desktop.State.Health.Status = 'healthy'
    $statusCode = '401'
    Assert-Condition ((Get-DesktopStatus $services $settings) -ne 'ready') '拒绝认证时不能打开桌面'
    $challenge = 'open'
    Assert-Failure { Wait-Desktop $settings 1 } '未要求登录'
    Assert-Failure { Wait-Desktop $settings 0 } '超时'
    $services.net.NetworkSettings.Ports.'3000/tcp'[0].HostIp = '0.0.0.0'
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'binding') '意外监听地址'
    $services = Get-GoldCageServices
    $services.desktop.Config.Env = @()
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'credentials') '旧版免密桌面没有触发重新配置'
    $services.desktop.Config.Image = 'previous'
    Assert-Condition ((Get-DesktopStatus $services $settings) -eq 'image') '旧镜像没有触发更新'
    Assert-Failure { Start-Box $settings $true @{} } '网关镜像拉取失败'
    Assert-Failure { Invoke-ExistingBox update } '应用更新失败'
    [IO.File]::WriteAllText($EnvFile, 'BOX_HOSTNAME=sample')
    Invoke-ExistingBox stop 6>$null
    Assert-Condition ($stopped -and -not (Get-EnvValue DESKTOP_PASSWORD)) '旧配置应能停机且不写入密码'
    $containers[0].Config.Labels.'com.docker.compose.project.working_dir' = 'C:/another/project'
    Assert-Failure { Get-GoldCageServices } '其他目录'
    Write-Host 'Windows 启动、认证、更新和配置保护测试通过。'
} finally {
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key]) }
    Remove-Item -LiteralPath $override, $EnvFile, $customConfig, $defaultConfig, $proxyTemplate, $hostTemplate -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $proxyDir -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $Root
}
