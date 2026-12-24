#!/bin/bash
# 由宿主机 authorized_keys 强制调用。每把密钥有单独的任务、日志和 tmux socket。
set -eu
umask 077
export LC_ALL=C PATH=/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin:/usr/local/bin
unset BASH_ENV ENV CDPATH
deny() { echo '未获准的宿主机任务。' >&2; exit 126; }
valid() { [[ "$1" =~ ^[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}$ ]]; }
allowed() { valid "$1" && [ -f "tasks/$1" ] && [ ! -L "tasks/$1" ] && [ -x "tasks/$1" ]; }
cd -P "$(dirname "$0")"
[ -d tasks ] && [ ! -L tasks ] && [ ! -L jobs ] || deny
exec </dev/null
request=${SSH_ORIGINAL_COMMAND:-}
unset SSH_ORIGINAL_COMMAND
case "$request" in
  check) echo goldcage-tasks-v1; exit 0 ;;
  ls)
    for f in tasks/*; do
      task=${f#tasks/}
      if allowed "$task"; then echo "$task"; fi
    done
    exit 0 ;;
  run\ *)
    task=${request#run }
    allowed "$task" || deny
    exec /usr/bin/env -i HOME="$HOME" PATH="$PATH" "$PWD/tasks/$task" ;;
  start\ *|wait\ *|attach\ *|log\ *|kill\ *) ;;
  *) deny ;;
esac
action=${request%% *}
args=${request#* }
name=${args%% *}
valid "$name" || deny
mkdir -p jobs
job="jobs/$name"
# 文件名长度固定，避免在 macOS 上超过 Unix socket 路径上限。
socket="gc-$(basename "$PWD")"
session() { tmux -L "$socket" "$@"; }
if [ "$action" = start ]; then
  task=${args#* }
  [ "$args" = "$name $task" ] && allowed "$task" || deny
  command -v tmux >/dev/null || { echo '后台任务需要在宿主机安装 tmux。' >&2; exit 5; }
  mkdir "$job" || { echo '作业名已使用，请选新名字。' >&2; exit 1; }
  : > "$job/log"
  # 仅将严格校验过的任务、作业名作为位置参数传递，绝不解释客户端提供的命令行。
  session new-session -d -c "$PWD" -s "$name" /bin/bash -c \
    '/usr/bin/env -i HOME="$HOME" PATH="$PATH" "$PWD/tasks/$1" </dev/null >"jobs/$2/log" 2>&1; echo "$?" >"jobs/$2/exit"' \
    hostrun "$task" "$name" || { echo 125 > "$job/exit"; exit 125; }
  echo "$name"
  exit 0
fi
[ "$name" = "$args" ] && [ -f "$job/log" ] || deny
case "$action" in
  log) exec tail -n 100 "$job/log" ;;
  kill) session kill-session -t "=$name"; echo 130 > "$job/exit"; exit 0 ;;
  attach|wait)
    while [ ! -s "$job/exit" ]; do
      session has-session -t "=$name" 2>/dev/null || { [ -s "$job/exit" ] || exit 125; }
      sleep 1
    done
    if [ "$action" = attach ]; then cat "$job/log"; else tail -n 30 "$job/log"; fi
    exit "$(cat "$job/exit")" ;;
  *) deny ;;
esac
