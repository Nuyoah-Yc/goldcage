#!/usr/bin/env bash
# 离线回归测试。只在新建的临时目录中读写配置，替代所有 Docker 和 HTTP 请求。
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
base="$(mktemp -d /tmp/goldcage-linux.XXXXXXXX)"
readonly base
trap '[[ "$base" == /tmp/goldcage-linux.???????? && -d "$base" && ! -L "$base" ]] && rm -rf -- "$base"' EXIT
mkdir -p "$base"/{bin,mac,linux,proxy}
cp .env.example compose.yaml compose.dmi.yaml "$base/"
cp mac/lib-*.sh "$base/mac/"
cp proxy/sing-box*.json.example "$base/proxy/"
cp linux/compose.linux.yaml "$base/linux/"
sed -e 's|-c /dev/net/tun|-c /dev/null|' -e 's/"$port" 300 /"$port" 3 /' linux/goldcage.sh > "$base/linux/goldcage.sh"
cd "$base"
cat > bin/docker <<'MOCK'
#!/usr/bin/env bash
set -eu
echo "$*" >> calls
case "$*" in
  info|"compose version"|"buildx version") ;;
  "ps -a --filter label=com.docker.compose.project=goldcage "*) echo "${OWNER:-$PWD}" ;;
  "image inspect -f {{.Id}} goldcage-desktop:3") echo image-id ;;
  "image inspect goldcage-desktop:3") test -e built ;;
  "volume create desktop_config") ;;
  "run --rm --network none --entrypoint test goldcage-desktop:3 -d /sys/devices/virtual/dmi/id") exit "${DMI:-0}" ;;
  "inspect -f "*".State.Health.Status"*" desktop-id") echo healthy ;;
  "inspect -f "*".State.Health.Status"*" net-id") echo net-id ;;
  "inspect -f {{.HostConfig.NetworkMode}} desktop-id") echo container:net-id ;;
  "inspect -f {{.Image}} desktop-id") echo image-id ;;
  "inspect -f {{.State.StartedAt}} net-id") echo "${NET_AT:-2026-01-01T00:00:00.5Z}" ;;
  "inspect -f {{.State.StartedAt}} desktop-id") echo 2026-01-01T00:00:09.123456789Z ;;
  "port net-id 3000/tcp") echo "${MAPPING:-127.0.0.1:3000}" ;;
  "port net-id 3001/tcp") exit 1 ;;
  "exec -i desktop-id curl -q --config - "*)
    read -r line
    pass="$(sed -n 's/^DESKTOP_PASSWORD=//p' .env)"
    test "$line" = "user = \"desktop:$pass\""
    echo 200 ;;
  "compose -p goldcage --env-file .env -f compose.yaml -f linux/compose.linux.yaml "*)
    test -z "${PROXY_URL:-}${MIHOMO_SECRET:-}${COMPOSE_PROFILES:-}"
    case "$*" in
      *" config --quiet"|*" ps --all"|*" stop"|*" restart desktop"|*" logs --tail 80 net desktop"|*" up -d"|*" up -d --wait --wait-timeout 120 mihomo") ;;
      *" build") test "${BUILD_FAIL:-0}" = 0 && touch built ;;
      *" ps --status running -q desktop") echo desktop-id ;;
      *" ps --status running -q net") echo net-id ;;
      *" exec -T -u root desktop /usr/local/bin/box-check"|*" exec -T -u root desktop /usr/local/bin/box-update") exit "${APP_STATUS:-0}" ;;
      *) exit 2 ;;
    esac ;;
  *) exit 2 ;;
esac
MOCK
cat > bin/curl <<'MOCK'
#!/usr/bin/env bash
[[ "$*" == *" http://127.0.0.1:3000/" ]] || exit 1
printf 'HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm="Test"\r\n\r\n'
MOCK
chmod +x bin/docker bin/curl
export PATH="$base/bin:/usr/bin:/bin" HOME="$base"
unset -f docker curl 2>/dev/null || true
[[ "$(command -v docker)" = "$base/bin/docker" && "$(command -v curl)" = "$base/bin/curl" ]]
export PROXY_URL=ignored MIHOMO_SECRET=ignored COMPOSE_PROFILES=ignored
gc() { bash linux/goldcage.sh "$@" > output 2>&1 || { cat output >&2; return 1; }; }
reject() { if bash linux/goldcage.sh "$@" > output 2>&1; then echo "命令意外成功：$*" >&2; exit 1; fi; }

reject init --proxy 65536
reject init --proxy localhost:7890
reject init --proxy
test ! -e .env
gc init --proxy 7890
grep -Fxq 'PROXY_URL=http://host.docker.internal:7890' .env
diff --strip-trailing-cr proxy/sing-box.json.example proxy/sing-box.json
if [[ "$OSTYPE" = linux* ]]; then test "$(stat -c %a .env)" = 600; fi
rm .env proxy/sing-box.json
gc init --proxy 192.168.1.9:7891
test ! -e calls
grep -q '^DESKTOP_PASSWORD=[a-f0-9]\{48\}$' .env
grep -q '^BOX_HOSTNAME=[a-z]' .env
grep -Fxq 'PROXY_URL=http://192.168.1.9:7891' .env
grep -Fxq 'BOX_SCALE=1' .env
grep -Fq '"server": "192.168.1.9"' proxy/sing-box.json
grep -Fq '"server_port": 7891' proxy/sing-box.json
grep -Fq '"server": "1.1.1.1"' proxy/sing-box.json
cp .env saved
cp proxy/sing-box.json saved.json
reject init --mihomo
rm proxy/sing-box.json
gc init
cmp .env saved
cmp proxy/sing-box.json saved.json
printf '\nOTHER=$(touch unexpected)\n' >> .env
echo '# user override' > compose.override.yaml
gc start
test ! -e unexpected
grep -Fq 'http://127.0.0.1:3000/' output
grep -Fq -- '-f linux/compose.linux.yaml -f compose.override.yaml -f compose.dmi.yaml up -d' calls
test "$(grep -c ' build$' calls)" = 1
gc start
test "$(grep -c ' build$' calls)" = 1
# 网关单独重启过时，要连带重启桌面，否则桌面一直断网
if grep -q ' restart desktop$' calls; then exit 1; fi
NET_AT=2026-01-01T00:05:00Z gc start
test "$(grep -c ' restart desktop$' calls)" = 1
gc status
gc logs
gc update
APP_STATUS=1 reject check
gc stop
if grep -Fq "$(sed -n 's/^DESKTOP_PASSWORD=//p' .env)" calls output; then exit 1; fi
OWNER=/elsewhere reject stop
: > calls
BUILD_FAIL=1 reject rebuild
if grep -qE ' (stop|down|up|start)( |$)' calls; then exit 1; fi
DMI=125 reject start
MAPPING=0.0.0.0:3000 reject start

rm .env proxy/sing-box.json compose.override.yaml
: > calls
gc init --mihomo
grep -Fxq 'COMPOSE_PROFILES=mihomo' .env
grep -Fxq 'PROXY_URL=' .env
grep -Eq '^MIHOMO_SECRET=[a-f0-9]{48}$' .env
diff --strip-trailing-cr proxy/sing-box.json proxy/sing-box.mihomo.json.example
cp .env saved
DMI=1 gc rebuild
cmp .env saved
grep -Fq 'up -d --wait --wait-timeout 120 mihomo' calls
grep -Fq '127.0.0.1:9091' output
if grep -q 'compose.dmi.yaml' calls; then exit 1; fi
cp proxy/sing-box.json.example proxy/sing-box.json
gc init
grep -q 'SINGBOX_CONFIG' output
cmp proxy/sing-box.json.example proxy/sing-box.json
echo 'Linux 部署离线测试通过。'
