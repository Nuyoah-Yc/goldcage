#!/bin/bash
# bash mac/test-goldcage.sh。所有配置都在临时目录，模拟 Docker 和 HTTP。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1
fixture="$(mktemp -d "${TMPDIR:-/tmp}/goldcage-check.XXXXXXXX")" || exit 1
readonly fixture
trap 'rm -rf -- "$fixture"' EXIT
mkdir -p "$fixture/mac" "$fixture/proxy" || exit 1
cp mac/lib-*.sh mac/rebuild.command "$fixture/mac/" || exit 1
cp proxy/sing-box*.example "$fixture/proxy/" || exit 1
cd "$fixture" || exit 1
export HOME="$PWD"
unset ENV_FILE
. mac/lib-instance.sh
fail() { echo "$*" >&2; exit 1; }

expect() { "$@" || fail "测试失败（第 $BASH_LINENO 行）"; }
reject() { if "$@"; then fail "未按预期拒绝（第 $BASH_LINENO 行）"; fi; }
ask_proxy() { :; }
lsof() { return 1; }
curl() {
  [[ "$*" == *" http://127.0.0.1:3000/" ]] || return 1
  printf 'HTTP/1.1 %s Test\r\nWWW-Authenticate: %s realm="Test"\r\n\r\n' "$status" "$header"
}
open() { [[ "$*" == *"http://127.0.0.1:3000" ]]; }
docker() {
  if [ -n "${LOGIN_PASSWORD:-}" ] && [[ "$*" == *"$LOGIN_PASSWORD"* ]]; then return 1; fi
  if [ "$1" = compose ] && [ -n "${DESKTOP_BIND:-}${DESKTOP_HTTPS_PORT:-}" ]; then return 1; fi
  case "$*" in
    "ps -a --filter label=com.docker.compose.project=goldcage "*) echo "${owner:-$PWD}" ;;
    "compose -p goldcage --env-file .env -f compose.yaml -f compose.override.yaml ps --status running -q desktop") echo desk ;;
    "compose -p goldcage --env-file .env -f compose.yaml -f compose.override.yaml ps --status running -q net") echo net ;;
    "inspect -f "*".State.Health.Status"*" net") echo net ;;
    "inspect -f "*".State.Health.Status"*" desk") echo "${health:-healthy}" ;;
    "inspect -f {{.HostConfig.NetworkMode}} desk") echo "$network" ;;
    "port net 3000/tcp") echo "${actual_http:-127.0.0.1:3000}" ;;
    "port net 3001/tcp") [ -n "${actual_https:-}" ] && echo "$actual_https" ;;
    "inspect -f {{.Image}} desk") echo current ;;
    "inspect -f {{.State.StartedAt}} net") echo "$net_at" ;;
    "inspect -f {{.State.StartedAt}} desk") echo 2026-01-01T00:00:09.1Z ;;
    "compose -p goldcage --env-file .env -f compose.yaml -f compose.override.yaml restart desktop") restarted=$((restarted + 1)); echo restarted > restarted ;;
    "exec -i desk curl -q --config - "*)
      local line
      read -r line
      [ "$line" = "user = \"$LOGIN_USER:$LOGIN_PASSWORD\"" ] || return 1
      echo "$auth" ;;
    "run --rm --network none --entrypoint test mocked -d /sys/devices/virtual/dmi/id") return "$dmi" ;;
    *" -f compose.override.yaml -f compose.dmi.yaml up -d --no-build") [ "$DESKTOP_IMAGE" = previous ] ;;
    *" -f compose.override.yaml stop") [ -n "$DESKTOP_PASSWORD" ] ;;
    *) return 1 ;;
  esac
}

echo 'user override' > compose.override.yaml
echo 'built-in DMI' > compose.dmi.yaml
echo '{}' > proxy/sing-box.json
printf '%s\n' 'BOX_HOSTNAME=host' 'DESKTOP_USER=desktop' 'DESKTOP_PASSWORD=' 'DATA_DIR=/here' \
  'SKILLS_DIR=/private' 'CODE_DIR=/here' 'DOWNLOADS_DIR=/private' 'DESKTOP_DIR=/here' 'MEM_LIMIT=6g' > .env
expect instance_use default
expect dc stop
owner=/another/root reject verify_project 2>/dev/null
expect ensure_credentials >/dev/null
first="$LOGIN_PASSWORD"
expect test "${#first}" = 48
expect ensure_credentials >/dev/null
expect test "$first" = "$LOGIN_PASSWORD"
set_env DESKTOP_BIND 0.0.0.0
set_env DESKTOP_HTTPS_PORT 3100
expect new_instance mock >/dev/null
expect test "$(get_env DESKTOP_BIND)" = 127.0.0.1
expect test -z "$(get_env DESKTOP_HTTPS_PORT)"
expect test "$(get_env DESKTOP_PORT)" = 3101
expect test "$(get_env DATA_VOLUME)" = desktop-mock_config
expect test "$(get_env MEM_LIMIT)" = 6g
expect test "$(get_env DESKTOP_PASSWORD)" != "$first"
for key in SKILLS_DIR DESKTOP_DIR DOWNLOADS_DIR CODE_DIR DATA_DIR; do expect test -z "$(get_env "$key")"; done

# 拖进终端的路径会带反斜杠转义；带引号的原样保留
expect test "$(clean_path '/Users/me/Data\ \(1\)\&x/ ')" = '/Users/me/Data (1)&x'
expect test "$(clean_path '"/Users/me/a b"')" = '/Users/me/a b'

# 默认实例使用内置 Mihomo 时，新实例要从普通模板开始，不能指向别人的 mihomo
cp proxy/sing-box.mihomo.json.example proxy/sing-box.json
expect new_instance other >/dev/null
expect cmp -s instances/other/sing-box.json proxy/sing-box.json.example
echo '{}' > proxy/sing-box.json

# 启用内置 Mihomo 时，首次运行直接用它的网关模板，并补上管理密钥
expect instance_use default
set_env COMPOSE_PROFILES mihomo
rm proxy/sing-box.json
expect first_run_default
expect cmp -s proxy/sing-box.json proxy/sing-box.mihomo.json.example
expect ensure_mihomo_secret
expect test "${#first}" = "$(get_env MIHOMO_SECRET | tr -d '\n' | wc -c | tr -d ' ')"
set_env COMPOSE_PROFILES ''

# 网关单独重启过才重启桌面
restarted=0
net_at=2026-01-01T00:00:01.99Z expect reattach_desktop
expect test ! -e restarted
net_at=2026-01-01T00:05:00Z expect reattach_desktop >/dev/null
expect test -e restarted

expect instance_use default
expect read_credentials
auth=200; status=401; header=Basic; network=container:net
actual_http=0.0.0.0:3000; actual_https=0.0.0.0:3100
expect desktop_ready 3000 current
NO_BROWSER=0 expect open_desktop 3000
actual_http=127.0.0.1:3000 reject desktop_ready 3000 current
actual_https=127.0.0.1:3100 reject desktop_ready 3000 current
actual_https=0.0.0.0:3101 reject desktop_ready 3000 current
actual_https='' reject desktop_ready 3000 current
set_env DESKTOP_BIND ''
set_env DESKTOP_HTTPS_PORT ''
expect read_bindings
reject desktop_ready 3000 current
unset actual_http actual_https
actual_https=0.0.0.0:3100 reject desktop_ready 3000 current
DESKTOP_BIND=0.0.0.0 DESKTOP_HTTPS_PORT=3100 expect desktop_ready 3000 current
expect desktop_ready 3000 current
health=starting reject desktop_ready 3000 current
reject desktop_ready 3100 current
reject desktop_ready 3000 old
auth=403 reject desktop_ready 3000 current
status=200 reject desktop_ready 3000 current
header=Digest reject desktop_ready 3000 current
network=container:other reject desktop_ready 3000 current
reject wait_desktop 3000 0
dmi=0 expect apply_dmi_override mocked
DESKTOP_IMAGE=previous expect dc up -d --no-build
dmi=1 expect apply_dmi_override mocked
expect test "$USE_DMI" = 0
dmi=125 reject apply_dmi_override mocked 2>/dev/null
expect test "$(cat compose.override.yaml)" = 'user override'

# --check 子进程只允许以下只读操作，旧配置也不得被改写。
cat > docker <<'MOCK'
#!/bin/bash
case "$*" in
  info|"ps -a --filter label=com.docker.compose.project=goldcage "*) exit 0 ;;
  "compose -p goldcage --env-file .env -f compose.yaml -f compose.override.yaml config --quiet") exit 0 ;;
  *) touch unexpected; exit 1 ;;
esac
MOCK
chmod +x docker || exit 1
printf '%s\n' 'BOX_HOSTNAME=' 'DATA_DIR=.' 'DATA_VOLUME=mock' > .env
cp .env oldenv || exit 1
PATH="$PWD:/usr/bin:/bin" expect /bin/bash mac/rebuild.command --check default
expect cmp -s .env oldenv
expect test ! -e unexpected
expect test ! -e goldcage-backups
echo "Mac 启动、登录、实例隔离和只读检查测试通过。"
