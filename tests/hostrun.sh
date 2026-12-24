#!/bin/bash
# 本地测试。只在临时 HOME 内创建测试密钥和任务，不连接 SSH 服务。
set -euo pipefail
cd "$(dirname "$0")/.."
[ "$(id -u)" != 0 ] || { echo '请用普通用户运行此测试。' >&2; exit 2; }
tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
export HOME="$tmp/home"
mkdir -p "$HOME/.ssh"
file="$HOME/.ssh/authorized_keys"
ssh-keygen -qt ed25519 -N '' -f "$tmp/test"
echo '# keep existing entries' > "$file"
auth() { bash tools/hostrun/authorize.sh "$@" < "$tmp/test.pub" >/dev/null; }
denied() { if "$@" > /dev/null 2>&1; then echo "意外成功 $*" >&2; exit 1; fi; }
cat "$tmp/test.pub" >> "$file"
denied auth
auth --revoke
auth
auth
[ "$(grep -c '^restrict,command=' "$file")" = 1 ]
grep -q '^# keep existing entries$' "$file"
runner=("$HOME"/.ssh/goldcage/*/dispatch.sh)
run() { SSH_ORIGINAL_COMMAND="$1" bash "$runner"; }
[ "$(run check)" = goldcage-tasks-v1 ]
[ -z "$(run ls)" ]
task="$(dirname "$runner")/tasks/hello"
printf '%s\n' '#!/bin/bash' 'echo "hello $#"' > "$task"
chmod +x "$task"
[ "$(run ls)" = hello ]
[ "$(run 'run hello')" = 'hello 0' ]
for request in '' 'run missing' 'run hello args' 'run ../hello' 'ls extra' 'run hello; true' 'start job hello extra' 'kill ../job'; do
  denied run "$request"
done
denied bash desktop/root/usr/local/bin/hostrun -H pwd
denied bash desktop/root/usr/local/bin/hostrun 'hello; true'
if command -v tmux >/dev/null; then
  run 'start testjob hello'
  [ "$(run 'wait testjob')" = 'hello 0' ]
  [ "$(run 'log testjob')" = 'hello 0' ]
fi
auth --revoke
[ "$(cat "$file")" = '# keep existing entries' ]
echo 'hostrun tests passed'
