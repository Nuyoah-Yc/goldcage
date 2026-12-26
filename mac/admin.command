#!/bin/bash
# 双击启动 GoldCage 网页管理后台。也可以在终端里带命令运行，例如 mac/admin.command stop、mac/admin.command reset-password
cd "$(dirname "$0")/.." || exit 1
# shellcheck source=lib-instance.sh
. mac/lib-instance.sh
ensure_docker
# Docker Desktop 自带的代理会沿用系统的代理设置，构建时更容易连通
export BUILD_PROXY="${BUILD_PROXY-http://http.docker.internal:3128}"
bash linux/admin.sh "$@" || fail "操作没有完成，请查看上面的说明"
case "${1:-start}" in
  start|rebuild|reset-password)
    port="$(docker compose -f compose.admin.yaml port frontend 80 2>/dev/null | head -n 1)"
    [ "${NO_BROWSER:-0}" = 1 ] || open "http://127.0.0.1:${port##*:}"
    ;;
esac
