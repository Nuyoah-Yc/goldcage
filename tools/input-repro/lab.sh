#!/bin/bash
# 隔离的输入测试台：在 GoldCage 桌面容器里另起一块虚拟屏 :99、一个只监听 127.0.0.1:3099 的
# Selkies、一个临时配置的测试 Chrome（DevTools 端口 9399，打开 page.html 的文本框）。
# 不碰正在使用的桌面 :1 和端口 3000。
#
#   lab.sh start           启动；测试 Chrome 使用 keysync 输入法模块（修复后的状态）
#   KEYSYNC=0 lab.sh start 启动；测试 Chrome 不用 keysync（修复前的状态，用来复现丢字）
#   RESERVE=0 lab.sh start 启动；不预占键码（默认预占 RESERVE_KEYCODES，和桌面的 30-user-setup 一致）
#   RESERVE_KEYCODES="8 93 97" lab.sh start   指定预占哪些键码
#   KEYSYNC_SO=/path/im-keysync.so lab.sh start   用指定的模块文件（测试改动过的模块，不用重建镜像）
#   KEYSYNC_LOG=/path/log lab.sh start              模块把看到的每个按键写进日志
#   lab.sh chrome-pid      打印测试 Chrome 主进程 PID（给 stall.sh 用）
#   lab.sh stop            停掉并删除脚本创建的测试目录
#   LAB_DIR 必须是未使用的绝对路径。不会接管已有目录，包括旧版本留下的无标记目录。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
LAB="${LAB_DIR:-/tmp/input-lab}"
MARKER="$LAB/.input-lab-owner"
SELKIES=/opt/selkies/bin/selkies
XVFB=/opt/selkies/libexec/selkies/Xvfb
CHROME=/opt/google/chrome/chrome

fail() { echo "lab.sh: $*" >&2; exit 1; }
[[ "$LAB" = /* && "$LAB" != / && "$LAB" = "$(realpath -ms -- "$LAB")" ]] || fail "LAB_DIR 必须是规范的绝对路径，不能为根目录"

# 标记绑定创建者和该目录的设备号、inode，不能拿另一个目录的标记来清理。
lab_id() { stat -c 'input-repro-v1:%u:%d:%i' -- "$LAB"; }
check_lab() {
  local id
  [ -d "$LAB" ] && [ ! -L "$LAB" ] && [ -O "$LAB" ] &&
    [ -f "$MARKER" ] && [ ! -L "$MARKER" ] && [ -O "$MARKER" ] &&
    id="$(lab_id)" && [ "$id" = "$(cat -- "$MARKER")" ] ||
    fail "路径不是本脚本创建的专用目录，已保留原内容。请指定一个尚不存在的 LAB_DIR。"
}

# 只操作本次启动记录且命令行仍匹配的进程，避免 pkill 误匹配其他桌面。
lab_pid() {
  local pid
  [ -f "$LAB/$1.pid" ] || return 1
  read -r pid < "$LAB/$1.pid" || return 1
  [[ "$pid" =~ ^[1-9][0-9]+$ ]] && [ -O "/proc/$pid" ] &&
    grep -Fxzq -- "$2" "/proc/$pid/cmdline" 2>/dev/null || return 1
  printf '%s\n' "$pid"
}

chrome_pid() {
  check_lab
  lab_pid chrome "--user-data-dir=$LAB/chrome"
}

stop_process() {
  local pid
  pid="$(lab_pid "$@")" || return 0
  kill -- "$pid" 2>/dev/null || true
  for _ in {1..30}; do
    lab_pid "$@" >/dev/null || return 0
    sleep 0.1
  done
  fail "测试进程 $1 没有退出，已保留测试目录"
}

stop() {
  if [ ! -e "$LAB" ] && [ ! -L "$LAB" ]; then return 0; fi
  check_lab
  stop_process guard "$LAB/guard.py"
  stop_process chrome "--user-data-dir=$LAB/chrome"
  stop_process selkies "--port=3099"
  stop_process xvfb ":99"
  check_lab
  rm -rf --one-file-system -- "$LAB"
  echo "测试台已停止"
}

start() {
  stop >/dev/null
  mkdir -m 700 -- "$LAB"
  lab_id > "$MARKER"
  mkdir -m 700 "$LAB/xdg" "$LAB/chrome"
  env -i HOME="$LAB" PATH=/usr/bin:/bin "$XVFB" :99 -screen 0 1600x1000x24 -nolisten tcp -noreset \
    >"$LAB/xvfb.log" 2>&1 &
  echo $! > "$LAB/xvfb.pid"
  sleep 2
  lab_pid xvfb ":99" >/dev/null || fail "测试 Xvfb 未启动，请检查 xvfb.log"
  # 和真实桌面一样预占这 4 个键码（见 desktop/root/custom-cont-init.d/30-user-setup），要在 Selkies 启动前做
  if [ "${RESERVE:-1}" = 1 ]; then
    for kc in ${RESERVE_KEYCODES:-8 93 197 202}; do
      DISPLAY=:99 xmodmap -e "keycode $kc = VoidSymbol"
    done
  fi
  env -i HOME="$LAB" PATH=/opt/selkies/bin:/usr/bin:/bin DISPLAY=:99 XDG_RUNTIME_DIR="$LAB/xdg" LANG=en_US.UTF-8 \
    "$SELKIES" --addr=127.0.0.1 --port=3099 --enable-basic-auth=false --audio-enabled=false \
    --microphone-enabled=false --gamepad-enabled=false --webcam-enabled=false --printing-enabled=false \
    --enable-clipboard=false --encoder=jpeg >"$LAB/selkies.log" 2>&1 &
  echo $! > "$LAB/selkies.pid"
  local im=()
  if [ "${KEYSYNC:-1}" = 1 ]; then
    im=(GTK_IM_MODULE=keysync)
    if [ -n "${KEYSYNC_SO:-}" ]; then
      "$(ls /usr/lib/*/libgtk-3-0*/gtk-query-immodules-3.0 | head -n1)" "$KEYSYNC_SO" >"$LAB/immodules.cache"
      im+=(GTK_IM_MODULE_FILE="$LAB/immodules.cache")
    fi
    [ -n "${KEYSYNC_LOG:-}" ] && im+=(KEYSYNC_LOG="$KEYSYNC_LOG")
  fi
  env -i HOME="$LAB" PATH=/usr/bin:/bin DISPLAY=:99 LANG=en_US.UTF-8 "${im[@]}" \
    "$CHROME" --user-data-dir="$LAB/chrome" --no-first-run --no-default-browser-check \
    --password-store=basic --remote-debugging-port=9399 --window-position=0,0 --window-size=1500,900 \
    --app="file://$HERE/page.html" >"$LAB/chrome.log" 2>&1 &
  echo $! > "$LAB/chrome.pid"
  sleep 6
  lab_pid selkies "--port=3099" >/dev/null || fail "测试 Selkies 未启动，请检查 selkies.log"
  chrome_pid >/dev/null || fail "测试 Chrome 未启动，请检查 chrome.log 与沙箱配置"
  # Chrome 托管策略会自动装 Claude 插件并弹出登录页：关掉测试页以外的标签，只留测试页
  # Chrome 托管策略装的 Claude 插件会反复弹出登录页、抢走焦点：测试台运行期间在后台一直守着，
  # 关掉多余页面并把测试页保持在前台（lab.sh stop 时结束）
  cat > "$LAB/guard.py" <<'GUARD'
import json, time, urllib.request
base = "http://127.0.0.1:9399/json"
while True:
    try:
        pages = [t for t in json.load(urllib.request.urlopen(base, timeout=2)) if t["type"] == "page"]
        extra = [t for t in pages if "page.html" not in t["url"]]
        for t in extra:
            urllib.request.urlopen(base + "/close/" + t["id"], timeout=2).read()
        if extra:
            for t in pages:
                if "page.html" in t["url"]:
                    urllib.request.urlopen(base + "/activate/" + t["id"], timeout=2).read()
    except Exception:
        pass
    time.sleep(0.5)
GUARD
  nohup python3 "$LAB/guard.py" >"$LAB/guard.log" 2>&1 &
  echo $! > "$LAB/guard.pid"
  sleep 3
  local pid; pid="$(chrome_pid)"
  # GTK 在第一次需要输入法时才加载模块，刚启动时查进程内存不准，所以只报告设置
  if [ "${KEYSYNC:-1}" = 1 ]; then ks="已启用（${KEYSYNC_SO:-镜像自带的模块}）"; else ks="未启用"; fi
  echo "测试台已启动：Selkies 127.0.0.1:3099，测试 Chrome PID $pid，keysync $ks，预占键码 $([ "${RESERVE:-1}" = 1 ] && echo "${RESERVE_KEYCODES:-8 93 197 202}" || echo 无)"
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  chrome-pid) chrome_pid ;;
  *) sed -n '2,10p' "$0"; exit 1 ;;
esac
