#!/usr/bin/env bash
# 面向本机 Linux Docker Engine 的默认实例，支持无图形界面的 SSH 会话。
set -uo pipefail
cd -- "$(dirname -- "$0")/.." || exit 1
umask 077
# 复用实例、登录、端口校验和 DMI 探测，不调用 Mac 的交互和图形界面函数。
source mac/lib-instance.sh || exit 1
USE_LINUX_ENGINE=1
fail() { printf '错误：%s\n' "$*" >&2; exit 1; }
usage() {
  cat <<'EOF'
用法：bash linux/goldcage.sh 命令
  init [--proxy [主机:]端口 | --mihomo]   初始化配置，不启动容器
  start      补齐配置、按需构建并启动，默认使用宿主机混合代理端口 7890
  status     查看容器状态
  check      运行桌面自检
  update     更新桌面应用和 CLI
  rebuild    重新构建并应用镜像，请先备份数据并保存工作
  stop       停止容器，保留数据
  help       显示此说明
已有配置请直接编辑 .env 和 proxy/sing-box.json。修改代理文件后先 stop 再 start。
EOF
}

# Compose 的 shell 变量优先级高于 .env。实例设置仅从文件读取，不执行文件内容。
unset COMPOSE_PROFILES MIHOMO_SECRET HOST_PROXY_PORT MIHOMO_PANEL_PORT MIHOMO_DASHBOARD_PORT
unset PROXY_URL DESKTOP_IMAGE BOX_SCALE BOX_TZ UI_TITLE MEM_LIMIT SELKIES_USE_CSS_SCALING
unset SELKIES_MICROPHONE_ON_START SELKIES_WEBCAM_ON_START

init_config() {
  local host=host.docker.internal port=7890 profile="" config template secret proxy
  case "${1:-}" in
    --proxy)
      [[ $# = 2 && "$2" =~ ^(([a-zA-Z0-9][a-zA-Z0-9.-]*):)?([1-9][0-9]{0,4})$ ]] ||
        fail "请使用 --proxy 7890 或 --proxy 192.168.1.9:7890"
      host="${BASH_REMATCH[2]:-host.docker.internal}"
      port="${BASH_REMATCH[3]}"
      [ "$port" -le 65535 ] || fail "代理端口不能超过 65535"
      case "${host,,}" in 127.*|localhost|0.0.0.0) fail "宿主机代理请只填端口，并允许 Docker 网桥访问" ;; esac
      ;;
    --mihomo) [ $# = 1 ] || fail "请单独使用 --mihomo"; profile=mihomo ;;
    "") [ $# = 0 ] || fail "无效参数" ;;
    *) fail "未知初始化参数，请查看 help" ;;
  esac
  if [ $# -gt 0 ] && [[ -e .env || -e proxy/sing-box.json ]]; then
    fail "已有配置，未覆盖。请编辑 .env 和代理配置，或不带参数运行 init 补齐缺项。"
  fi
  command -v openssl >/dev/null || fail "请先安装 openssl"
  [[ ! -L .env && ! -L proxy/sing-box.json ]] || fail "请使用普通配置文件，避免覆盖符号链接"
  if [ ! -e .env ]; then
    cp .env.example .env || fail "无法创建 .env"
    ENV_FILE=.env
    set_env BOX_SCALE 1
    if [ "$profile" = mihomo ]; then
      set_env COMPOSE_PROFILES mihomo
      set_env PROXY_URL ""
    else
      set_env PROXY_URL "http://$host:$port"
    fi
  fi
  instance_use default || fail "无法读取 .env"
  [[ "$(get_env MIHOMO_WINDOWS)" != 1 ]] || fail "Linux 请使用 Compose Mihomo 模式，不能启用 MIHOMO_WINDOWS"
  ensure_hostname
  ensure_credentials
  profile="$(get_env COMPOSE_PROFILES)"
  template=proxy/sing-box.json.example
  if [[ ",$profile," == *,mihomo,* ]]; then
    template=proxy/sing-box.mihomo.json.example
    secret="$(get_env MIHOMO_SECRET)"
    if [ -z "$secret" ]; then
      secret="$(openssl rand -hex 24)" || fail "无法生成订阅管理密钥"
      set_env MIHOMO_SECRET "$secret"
    fi
    [ "${#secret}" -ge 24 ] || fail "MIHOMO_SECRET 至少需要 24 个字符"
  fi
  config="$(get_env SINGBOX_CONFIG)"; config="${config:-./proxy/sing-box.json}"
  if [ ! -e "$config" ] && [[ "$config" = ./proxy/sing-box.json || "$config" = proxy/sing-box.json ]]; then
    proxy="$(get_env PROXY_URL)"
    if [[ "$template" = proxy/sing-box.json.example && "$proxy" =~ ^https?://([a-zA-Z0-9.-]+):([1-9][0-9]{0,4})/?$ ]]; then
      host="${BASH_REMATCH[1]}"
      port="${BASH_REMATCH[2]}"
      [ "$port" -le 65535 ] || fail "请检查 PROXY_URL 的端口"
    fi
    # 只替换出站代理，不改 DNS 服务器。先写入临时文件，避免留下半份 JSON。
    local tmp
    tmp="$(mktemp proxy/.sing-box.XXXXXXXX)" || fail "无法创建代理临时配置"
    if ! sed -E "/\"outbounds\"/,/\}/ { s/\"server\": \"host.docker.internal\"/\"server\": \"$host\"/; s/\"server_port\": 7890/\"server_port\": $port/; }" \
       "$template" > "$tmp" || ! mv -- "$tmp" "$config"; then
      rm -f -- "$tmp"
      fail "无法生成 $config"
    fi
  fi
  [[ -f "$config" && -r "$config" ]] || fail "请检查 .env 中 SINGBOX_CONFIG 指向的配置文件"
  if [[ ",$profile," == *,mihomo,* ]] && ! grep -Eq '"server"[[:space:]]*:[[:space:]]*"mihomo"' "$config"; then
    echo "提示：已启用订阅管理，但当前代理文件未指向 mihomo。请核对 SINGBOX_CONFIG。" >&2
  fi
}

deploy() {
  local action="$1" image image_id volume port key dir panel
  [[ -c /dev/net/tun ]] || fail "找不到 /dev/net/tun，请检查宿主机的 TUN 支持"
  command -v curl >/dev/null || fail "请先安装 curl"
  init_config
  ensure_identity
  for key in DATA_DIR CODE_DIR DESKTOP_DIR DOWNLOADS_DIR SKILLS_DIR; do
    dir="$(get_env "$key")"
    [[ -z "$dir" || ( "$dir" = /* && -d "$dir" ) ]] || fail "$key 必须是已存在的绝对目录，或留空使用命名卷"
  done
  dc config --quiet || fail "Compose 配置无效"
  image="$(get_env DESKTOP_IMAGE)"; image="${image:-$DEFAULT_DESKTOP_IMAGE}"
  if [ "$action" = rebuild ] || ! docker image inspect "$image" >/dev/null 2>&1; then
    docker buildx version >/dev/null 2>&1 || fail "请安装 Docker Buildx 插件"
    dc build || fail "构建失败，尚未重建容器。请检查构建代理与镜像源。"
  fi
  image_id="$(docker image inspect -f '{{.Id}}' "$image")" || fail "找不到镜像 $image"
  apply_dmi_override "$image" || fail "无法检测 DMI，未启动桌面"
  dc config --quiet || fail "最终 Compose 配置无效"
  if [ -z "$(get_env DATA_DIR)" ]; then
    volume="$(get_env DATA_VOLUME)"
    [[ "$volume" =~ ^[a-zA-Z0-9][a-zA-Z0-9_.-]*$ ]] || fail "DATA_VOLUME 格式无效"
    docker volume create "$volume" >/dev/null || fail "无法创建桌面数据卷"
  fi
  if [[ ",$(get_env COMPOSE_PROFILES)," == *,mihomo,* ]]; then
    dc up -d --wait --wait-timeout 120 mihomo || fail "Mihomo 启动失败"
    panel="$(get_env MIHOMO_PANEL_PORT)"
    echo "订阅管理：http://127.0.0.1:${panel:-9091}/ （用户 admin，密钥见 .env 的 MIHOMO_SECRET）"
  fi
  dc up -d || fail "启动失败，请检查端口和代理配置"
  port="$(get_env DESKTOP_PORT)"; port="${port:-3000}"
  echo "等待桌面启动和登录验证..."
  wait_desktop "$port" 300 "$image_id" || fail "桌面未通过就绪检查。请用 status 检查容器状态。"
  echo "桌面已就绪：http://127.0.0.1:$port/"
}

action="${1:-help}"
case "$action" in
  help|-h|--help) usage; exit 0 ;;
  init) shift; init_config "$@"; echo "配置已就绪。运行 bash linux/goldcage.sh start 启动。"; exit 0 ;;
  start|rebuild|status|check|update|stop) [ $# = 1 ] || fail "此命令不接受额外参数，请查看 help" ;;
  *) usage >&2; exit 2 ;;
esac
docker info >/dev/null 2>&1 || fail "请检查本机 Docker Engine 是否运行及当前用户的访问权限"
docker compose version >/dev/null 2>&1 || fail "请安装 Docker Compose 插件"
PROJECT=goldcage
verify_project || fail "无法确认当前目录拥有此项目的容器"
case "$action" in
  start|rebuild) deploy "$action" ;;
  *)
    instance_use default || fail "请先运行 init 或 start"
    case "$action" in
      status) dc ps --all ;;
      stop) dc stop ;;
      check|update) dc exec -T -u root desktop "/usr/local/bin/box-$action" ;;
    esac
    ;;
esac
