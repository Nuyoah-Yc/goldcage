#!/usr/bin/env bash
# GoldCage 网页管理后台的控制脚本，适用于 Linux 和 macOS（mac/admin.command 调用本脚本，需兼容 bash 3.2）。
set -uo pipefail
cd -- "$(dirname -- "$0")/.." || exit 1
fail() { printf '错误：%s\n' "$*" >&2; exit 1; }
usage() {
  cat <<'USAGE'
用法：bash linux/admin.sh [命令]
  start            启动管理后台，第一次运行时构建镜像（默认）
  rebuild          代码更新后重新构建并启动
  stop             停止管理后台，正在运行的桌面不受影响
  status           查看各服务状态
  logs             查看后端最近的日志
  reset-password   忘记密码时，为 admin 重新生成密码并解除登录锁定
可用环境变量：ADMIN_BIND、ADMIN_PORT、ADMIN_DESKTOP_PORT、ADMIN_DESKTOP_LOCAL_PORT、ADMIN_BACKUP_DIR、BUILD_PROXY、MAVEN_MIRROR_URL、NPM_REGISTRY，说明见 docs/remote-desktop-admin.md。
USAGE
}
compose() { docker compose -f compose.admin.yaml "$@"; }

# 构建附带的来源证明里有时间，会让镜像每次都变。内容没改时镜像要保持不变，更新后台才不会重建 entry、断开打开着的桌面。
# 不写成编排里的 provenance: false，旧版 Compose 不认识它，会直接报错。
export BUILDX_NO_DEFAULT_ATTESTATIONS=1

# 默认的备份目录由 Docker 自动创建时，其他账号可以进入。里面有登录状态，提前建好并收紧权限。
prepare_backups() {
  local dir="${ADMIN_BACKUP_DIR:-./backups}"
  case "$dir" in
    /*|./*) [ -d "$dir" ] || (umask 077; mkdir -p "$dir") || fail "无法创建备份目录 $dir" ;;
  esac
}

show_address() {
  local address bind port password
  address="$(compose port frontend 80 2>/dev/null | head -n 1)"
  bind="${address%:*}"; port="${address##*:}"
  [[ "$port" =~ ^[0-9]+$ ]] || fail "无法读取管理后台的端口，请用 status 检查"
  echo "管理后台已启动：http://127.0.0.1:$port"
  if [ "$bind" = 0.0.0.0 ]; then echo "同一网络的其他设备用这台电脑的局域网 IP 打开，端口 $port。"; fi
  password="$(compose exec -T backend sh -c 'cat /data/initial-admin-password 2>/dev/null || true')"
  if [ -n "$password" ]; then echo "账号 admin，密码 $password（登录后请在右上角头像里修改，请勿分享截图）"; fi
}

start() {
  local image missing=0
  for image in goldcage-admin-backend:1 goldcage-admin-frontend:1 goldcage-admin-entry:1; do
    docker image inspect "$image" >/dev/null 2>&1 || missing=1
  done
  if [ "$1" = rebuild ] || [ "$missing" = 1 ]; then
    echo "正在构建管理后台，第一次通常需要几分钟..."
    compose build || fail "构建失败，请检查网络后重试。需要代理时设置 BUILD_PROXY=http://主机:端口"
  fi
  prepare_backups
  compose up -d --wait || fail "管理后台启动失败，请用 logs 查看原因"
  show_address
  if [ -z "$(docker images -q --filter label=org.opencontainers.image.title=GoldCage 2>/dev/null)" ]; then
    echo "还没有桌面镜像，新增桌面前请先构建（约 13 GB）：docker build -t goldcage-desktop:3 desktop"
  fi
}

reset_password() {
  compose exec -T backend sh -c 'umask 077; : > /data/reset-admin-password' || fail "后端没有在运行，请先运行 start"
  compose restart backend || fail "后端重启失败，请用 logs 查看原因"
  compose up -d --wait || fail "管理后台启动失败，请用 logs 查看原因"
  show_address
}

action="${1:-start}"
[ $# -le 1 ] || fail "此脚本只接受一个命令，请查看 help"
case "$action" in
  help|-h|--help) usage; exit 0 ;;
  start|rebuild|stop|status|logs|reset-password) ;;
  *) usage >&2; exit 2 ;;
esac
docker info >/dev/null 2>&1 || fail "请检查 Docker 是否运行及当前用户的访问权限"
docker compose version >/dev/null 2>&1 || fail "请安装 Docker Compose 插件"
case "$action" in
  start|rebuild) start "$action" ;;
  # 保留 entry 和 zerotier：打开着的桌面靠它们连接
  stop) compose stop frontend backend redis postgres || fail "停止失败，请查看上面的 Docker 报错"; echo "管理后台已停止，正在运行的桌面不受影响。" ;;
  status) compose ps --all ;;
  logs) compose logs --tail 80 backend ;;
  reset-password) reset_password ;;
esac
