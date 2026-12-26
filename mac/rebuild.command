#!/bin/bash
# 双击：构建镜像，停止桌面，备份命名数据卷，再重建桌面容器。
# 备份存在 ~/goldcage-backups/。本机目录需自行备份。回滚只恢复镜像。
#
#   rebuild.command                正式执行（桌面会重启，所有窗口关闭）；有多套实例时会让你选
#   rebuild.command --check        只检查 Compose 配置、数据目录或卷、备份空间
#   rebuild.command [--check] work 指定实例
cd "$(dirname "$0")/.." || exit 1
# shellcheck source=lib-instance.sh
. mac/lib-instance.sh
set -uo pipefail
CHECK=0; NAME=""
for a in "$@"; do case "$a" in --check) CHECK=1 ;; *) NAME="$a" ;; esac; done
log() { echo "[$(date '+%H:%M:%S')] $*"; }
pause() { [ -t 0 ] && { echo "按回车关闭"; read -r; }; }
fail() { log "失败：$*"; pause; exit 1; }

docker info >/dev/null 2>&1 || fail "Docker 没有运行"
instance_pick "${NAME}"
instance_use "${PICKED}" || fail "没有这个实例：${PICKED}"
log "实例：${INSTANCE}（compose 项目 ${PROJECT}）"
BAK_DIR="${HOME}/goldcage-backups"
VOL="$(volume_name)"
IMG="$(get_env DESKTOP_IMAGE)"; IMG="${IMG:-$DEFAULT_DESKTOP_IMAGE}"
PREV="${PROJECT}-desktop:previous"
PORT="$(get_env DESKTOP_PORT)"; PORT="${PORT:-3000}"
DATA_DIR="$(get_env DATA_DIR)"

# --check 到这里为止只读取状态，不生成身份、密码、目录，也不构建镜像或修改标签。
read_credentials
verify_project || fail "无法确认实例 $INSTANCE 的归属"
dc config --quiet || fail "Compose 配置检查失败"
if [ -z "${DATA_DIR}" ]; then
  docker volume inspect "${VOL}" >/dev/null 2>&1 || fail "找不到数据卷 ${VOL}"
  space_dir="${BAK_DIR}"; [ -d "$space_dir" ] || space_dir="$HOME"
  avail_kb="$(df -k "$space_dir" | awk 'NR==2{print $4}')"
  [ "${avail_kb:-0}" -gt $((10 * 1024 * 1024)) ] || fail "${BAK_DIR} 所在磁盘剩余不足 10 GB"
else
  [ -d "$DATA_DIR" ] || fail "找不到数据目录 $DATA_DIR"
  log "本机目录 ${DATA_DIR} 不会自动备份，请自行备份"
fi
if [ "${CHECK}" = 1 ]; then
  [ -n "$LOGIN_PASSWORD" ] || log "旧配置缺少桌面密码，正式启动或重建时将自动生成"
  log "配置与存储检查通过，未构建或测试新镜像，未修改实例"
  exit 0
fi
ensure_identity
ensure_credentials
if [ -z "$DATA_DIR" ]; then
  mkdir -p -m 700 "${BAK_DIR}" || fail "无法创建备份目录 ${BAK_DIR}"
fi

# 改名前（ClaudeBox）的默认实例属于 compose 项目 claudebox：把它当作"当前这套"来停止、备份，重建前再移除。
LEGACY=0; legacy_running && LEGACY=1
cur() { if [ "${LEGACY}" = 1 ]; then PROJECT=claudebox dc "$@"; else dc "$@"; fi; }
[ "${LEGACY}" = 1 ] && log "发现改名前的旧容器（项目 claudebox），会在重建时迁移到新项目 ${PROJECT}（数据卷不变）"

# 构建前先给当前容器用的镜像打上 :previous 标签，用于回滚。
# Docker 的 containerd 镜像存储里，镜像一旦失去标签就查不到了，所以必须在构建（标签被移走）之前打。
OLD_CONTAINER="$(cur ps -a -q desktop)" || fail "无法读取现有桌面容器"
OLD_ID=""
if [ -n "$OLD_CONTAINER" ]; then
  OLD_ID="$(docker inspect -f '{{.Image}}' "$OLD_CONTAINER")" || fail "无法确认原镜像"
fi
HAVE_PREV=0
if [ -n "${OLD_ID}" ]; then
  if [ "$(docker image inspect -f '{{.Id}}' "${IMG}" 2>/dev/null)" = "${OLD_ID}" ]; then
    docker tag "${IMG}" "${PREV}" && HAVE_PREV=1
  else
    docker tag "${OLD_ID}" "${PREV}" 2>/dev/null && HAVE_PREV=1
  fi
fi
if [ "${HAVE_PREV}" = 1 ]; then
  log "已把当前容器用的镜像标记为 ${PREV}，新容器起不来时用它回滚"
elif [ -n "${OLD_ID}" ]; then
  fail "无法保留现有镜像供回滚，已取消重建"
fi

log "1/6 构建镜像（只用缓存里的层时几秒钟就好）"
dc build -q desktop || fail "镜像构建失败，容器没有动"
if mihomo_enabled; then dc build -q mihomo || fail "Mihomo 镜像构建失败，容器没有动"; fi

NEW_ID="$(docker image inspect -f '{{.Id}}' "${IMG}")" || fail "找不到新镜像"
log "当前容器镜像：${OLD_ID:-（没有现有桌面容器）}"
log "新镜像：${NEW_ID}"
[ "$(docker run --rm --network none --entrypoint printenv "${IMG}" GTK_IM_MODULE)" = keysync ] || fail "新镜像里没有 GTK_IM_MODULE=keysync"
apply_dmi_override "${IMG}" || fail "DMI 检查失败，未停止容器"
dc config --quiet || fail "检查最终 Compose 配置失败，未停止容器"

log "2/6 停止桌面容器（网关容器不动）"
cur stop desktop || fail "停止桌面容器失败"

if [ -z "${DATA_DIR}" ]; then
  BAK="${BAK_DIR}/${VOL}-$(date +%Y%m%d-%H%M%S).tar.gz"
  log "3/6 备份数据卷 ${VOL} → ${BAK}（出现 \"socket ignored\" 是正常的：运行时套接字不需要备份）"
  if ! docker run --rm --network none --entrypoint tar -v "${VOL}":/src:ro -v "${BAK_DIR}":/bak "${IMG}" \
        czf "/bak/$(basename "${BAK}")" -C /src . \
     || ! tar tzf "${BAK}" >/dev/null 2>&1; then
    log "备份失败，按原样启动回去，不重建"
    cur start desktop || fail "备份失败（${BAK}），原容器也未能启动"
    fail "备份失败（${BAK}），已调用原容器的启动命令，请检查桌面状态"
  fi
  log "备份完成：$(du -h "${BAK}" | cut -f1)"
else
  log "3/6 跳过打包备份（数据在本机目录 ${DATA_DIR}）"
fi

log "4/6 用新镜像重建桌面容器"
legacy_down || fail "旧版容器移除失败，未启动新容器"
if dc up -d --no-build && log "5/6 核对镜像、登录验证和数据目录" && wait_desktop "$PORT" 300 "$NEW_ID" && \
   [ "$(dc exec -T desktop printenv GTK_IM_MODULE 2>/dev/null)" = keysync ] && \
   dc exec -T desktop test -d /config/.config; then
  log "6/6 完成：桌面已用新镜像启动，GTK_IM_MODULE=keysync，数据目录 /config 在"
  log "在浏览器里重新打开 http://127.0.0.1:${PORT} 即可"
  pause; exit 0
fi

log "6/6 新容器启动或自检失败"
if [ -n "${BAK:-}" ]; then log "数据卷备份：$BAK"; else log "本机数据目录未打包备份：$DATA_DIR"; fi
[ "${HAVE_PREV}" = 1 ] || fail "没有可回滚的旧镜像"
# 仅回滚当前实例，不能把旧版镜像标记成其他实例也使用的新版镜像。
[ "$(docker image inspect -f '{{.Id}}' "$PREV")" = "$OLD_ID" ] || fail "回滚失败，原镜像标签已改变"
DESKTOP_IMAGE="$PREV" dc up -d --no-build || fail "回滚失败，旧镜像未能启动"
wait_desktop "$PORT" 300 "$OLD_ID" && dc exec -T desktop test -d /config/.config \
  || fail "旧镜像未通过回滚自检，请检查容器日志"
fail "重建失败，本次已使用 ${PREV} 启动并通过桌面自检。未还原数据，下次启动将重试新镜像。"
