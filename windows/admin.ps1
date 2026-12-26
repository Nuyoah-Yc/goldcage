# GoldCage 管理后台（网页版）Windows 启动脚本，由同目录的 admin.bat 调用
#   -Operation start  ：启动并打开管理后台；第一次运行时构建镜像
#   -Operation rebuild：代码更新后重新构建镜像并启动
#   -Operation stop   ：停止管理后台，正在运行的桌面不受影响
#   -Operation reset-password：忘记密码时，为 admin 重新生成密码并解除登录锁定
param([ValidateSet('start', 'rebuild', 'stop', 'reset-password')][string]$Operation = 'start')

# 复用桌面控制脚本里的函数（Fail、Ensure-Docker、Get-Browser），点引用只加载函数，不执行操作
. (Join-Path $PSScriptRoot 'goldcage.ps1')

$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$Root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $Root -ErrorAction Stop
$Compose = @('compose', '-f', 'compose.admin.yaml')

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail '未找到 Docker，请安装 Docker Desktop。' }
Ensure-Docker

if ($Operation -eq 'stop') {
    # 保留 entry 和 zerotier：打开着的桌面靠它们连接
    docker @Compose stop frontend backend redis postgres
    if ($LASTEXITCODE -ne 0) { Fail '停止管理后台失败，请查看上面的 Docker 报错。' }
    Write-Host '管理后台已停止，正在运行的桌面不受影响。'
    exit 0
}

if ($Operation -eq 'reset-password') {
    docker @Compose exec -T backend sh -c 'umask 077; : > /data/reset-admin-password'
    if ($LASTEXITCODE -ne 0) { Fail '后端没有在运行，请先启动管理后台。' }
    docker @Compose restart backend
    if ($LASTEXITCODE -ne 0) { Fail '后端重启失败，请用 docker compose -f compose.admin.yaml logs backend 查看原因。' }
}

$needBuild = $Operation -eq 'rebuild'
foreach ($image in 'goldcage-admin-backend:1', 'goldcage-admin-frontend:1', 'goldcage-admin-entry:1') {
    docker image inspect $image *> $null
    if ($LASTEXITCODE -ne 0) { $needBuild = $true }
}
if ($needBuild) {
    # Docker Desktop 自带的代理会沿用 Windows 的代理设置；本机开着 TUN 模式的代理软件时，构建容器直连往往不通
    if (-not $env:BUILD_PROXY) { $env:BUILD_PROXY = 'http://http.docker.internal:3128' }
    # 构建附带的来源证明里有时间，会让镜像每次都变。内容没改时镜像要保持不变，更新后台才不会重建 entry、断开打开着的桌面
    $env:BUILDX_NO_DEFAULT_ATTESTATIONS = '1'
    Write-Host '正在构建管理后台，第一次通常需要几分钟...' -ForegroundColor Yellow
    docker @Compose build
    if ($LASTEXITCODE -ne 0) { Fail '构建失败，请检查网络后重试，或查看上面的报错。' }
}

docker @Compose up -d --wait
if ($LASTEXITCODE -ne 0) { Fail '管理后台启动失败，请用 docker compose -f compose.admin.yaml logs backend 查看原因。' }

$address = [string](docker @Compose port frontend 80 | Select-Object -First 1)
if ($address -notmatch '^(.+):([0-9]+)$') { Fail '无法读取管理后台的端口，请检查 docker compose -f compose.admin.yaml ps。' }
$bind = $Matches[1]; $port = $Matches[2]
$url = "http://127.0.0.1:$port"
Write-Host "管理后台已启动：$url" -ForegroundColor Green
if ($bind -eq '0.0.0.0') {
    # 只列出有默认网关的网卡，排除虚拟机和 WSL 的内部网卡
    $lan = @(Get-NetIPConfiguration -ErrorAction SilentlyContinue | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } | ForEach-Object { $_.IPv4Address.IPAddress })
    foreach ($ip in $lan) { Write-Host "同一网络的其他设备访问：http://${ip}:$port" -ForegroundColor Green }
}
$password = docker @Compose exec -T backend sh -c 'cat /data/initial-admin-password 2>/dev/null || true'
if ($password) {
    Write-Host "账号 admin，密码 $password（登录后请在右上角头像里修改，请勿分享截图）" -ForegroundColor Yellow
}
if (-not (docker images -q --filter label=org.opencontainers.image.title=GoldCage)) {
    Write-Host '还没有桌面镜像，新增桌面前请先构建（约 13 GB）：docker build -t goldcage-desktop:3 desktop' -ForegroundColor Yellow
}
Start-Process $url
Start-Sleep -Seconds 5
