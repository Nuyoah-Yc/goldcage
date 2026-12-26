#!/usr/bin/env bash
# 离线测试管理后台脚本。只在临时目录中运行，所有 Docker 命令都由替身响应。
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
base="$(mktemp -d "${TMPDIR:-/tmp}/goldcage-admin.XXXXXXXX")"
readonly base
trap 'rm -rf -- "$base"' EXIT
mkdir -p "$base"/{bin,linux}
cp linux/admin.sh "$base/linux/"
cp compose.admin.yaml "$base/"
cd "$base"
cat > bin/docker <<'MOCK'
#!/usr/bin/env bash
set -eu
echo "$*" >> calls
case "$*" in
  info|"compose version") ;;
  "image inspect goldcage-admin-"*) test -e built ;;
  "images -q --filter label=org.opencontainers.image.title=GoldCage") echo "${DESKTOP_IMAGE_ID:-}" ;;
  "compose -f compose.admin.yaml build") test "${BUILD_FAIL:-0}" = 0 && touch built ;;
  "compose -f compose.admin.yaml up -d --wait"|"compose -f compose.admin.yaml stop frontend backend redis postgres"|"compose -f compose.admin.yaml ps --all") ;;
  "compose -f compose.admin.yaml port frontend 80") echo "${MAPPING:-0.0.0.0:5173}" ;;
  *" exec -T backend sh -c "*reset-admin-password) test "${STOPPED:-0}" = 0 && touch marked ;;
  "compose -f compose.admin.yaml restart backend") test -e marked && echo new-password > password ;;
  *" exec -T backend sh -c cat "*) cat password 2>/dev/null || true ;;
  *) echo "未预期的调用 $*" >&2; exit 2 ;;
esac
MOCK
chmod +x bin/docker
export PATH="$base/bin:/usr/bin:/bin"
run() { bash linux/admin.sh "$@" > output 2>&1 || { cat output >&2; return 1; }; }
reject() { if bash linux/admin.sh "$@" > output 2>&1; then echo "命令意外成功：$*" >&2; exit 1; fi; }

reject unknown
reject start extra
test ! -e calls
BUILD_FAIL=1 reject
if grep -q ' up ' calls; then exit 1; fi
run
grep -q 'http://127.0.0.1:5173' output
grep -q '局域网 IP' output
grep -q '还没有桌面镜像' output
test "$(grep -c ' build$' calls)" = 2
if [[ "$OSTYPE" != msys* ]]; then test "$(ls -ld backups | cut -c1-10)" = drwx------; fi
MAPPING=127.0.0.1:15173 DESKTOP_IMAGE_ID=abc run start
grep -q 'http://127.0.0.1:15173' output
if grep -q '局域网\|桌面镜像' output; then exit 1; fi
test "$(grep -c ' build$' calls)" = 2
run rebuild
test "$(grep -c ' build$' calls)" = 3
run reset-password
grep -q 'new-password' output
STOPPED=1 reject reset-password
run stop
run status
echo '管理后台脚本离线测试通过。'
