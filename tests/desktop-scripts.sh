#!/bin/bash
# 从仓库根目录运行 bash tests/desktop-scripts.sh。所有文件均在隔离临时目录，外部命令使用替身。
set -euo pipefail
cd "$(dirname "$0")/.."
bin=desktop/root/usr/local/bin
init=desktop/root/custom-cont-init.d
lab=tools/input-repro/lab.sh
for script in "$bin"/{box-check,box-launchers,box-update,box-wallpaper,box-install-agy} "$init"/{05-locale-proxy,10-identity,30-user-setup,40-desktop} "$lab"; do
  bash -n "$script"
done

T="$(mktemp -d /tmp/desktop-tests.XXXXXXXX)"
export T
trap '[[ "$T" = /tmp/desktop-tests.???????? && -d "$T" && ! -L "$T" ]] && rm -rf -- "$T"' EXIT
mkdir -p "$T"/{bin,etc,config/Desktop,config/.local/bin,apps,run,fake-dmi}
export PATH="$T/bin:$PATH"
if command -v visudo >/dev/null; then
  sed -n '/^Defaults:abc /,/^abc ALL=(root)/p' "$init/30-user-setup" > "$T/sudoers"
  visudo -cqf "$T/sudoers"
fi
mock() {
  printf '#!/bin/bash\n%s\n' "$2" > "$T/bin/$1"
  chmod +x "$T/bin/$1"
}
expect_error() {
  if "$@" > "$T/output" 2>&1; then
    echo "Expected failure: $*" >&2
    exit 1
  fi
  if grep -q 'sensitive-test-string' "$T/output"; then echo 'Unredacted output' >&2; exit 1; fi
}

# 用临时 zoneinfo 和 etc 验证时区，路径穿越的目标故意设为实际存在的文件。
mkdir -p "$T"/{zoneinfo/America,etc/default,etc/profile.d,etc/apt/apt.conf.d}
echo 'TZif New York' > "$T/zoneinfo/America/New_York"
echo 'TZif Los Angeles' > "$T/zoneinfo/America/Los_Angeles"
echo 'TZif outside zoneinfo' > "$T/outside"
echo 'not a timezone' > "$T/zoneinfo/Invalid"
sed -e "s|/etc/|$T/etc/|g;s|/usr/share/zoneinfo|$T/zoneinfo|g" "$init/05-locale-proxy" > "$T/locale"
expect_error env TZ=America/Missing bash "$T/locale"
expect_error env TZ=Invalid bash "$T/locale"
expect_error env TZ=../outside bash "$T/locale"
test ! -e "$T/etc/localtime"
TZ=America/New_York bash "$T/locale"
cmp "$T/zoneinfo/America/New_York" "$T/etc/localtime"
grep -Fxq 'America/New_York' "$T/etc/timezone"
grep -Eq '^TZ="?America/New_York"?$' "$T/etc/environment"
grep -Eq '^export TZ="?America/New_York"?$' "$T/etc/profile.d/99-locale.sh"

# 未经脚本创建的目录，包括伪造、复制的旧标记，都不能清理。
mkdir "$T/work" "$T/session"
touch "$T/work/keep"
stat -c 'input-repro-v1:%u:%d:%i' "$T/session" > "$T/session/.input-lab-owner"
cp "$T/session/.input-lab-owner" "$T/work/"
expect_error env LAB_DIR="$T/work" bash "$lab" stop
test -f "$T/work/keep"
LAB_DIR="$T/session" bash "$lab" stop
test ! -e "$T/session"

# 没有单独挂载的工作目录要链接到用户数据卷，已挂载或已有文件的保持原样；重复执行结果不变。
mkdir -p "$T"/links/{skills,workspace/{Desktop,Downloads,code}}
touch "$T/links/workspace/Downloads/keep"
mock mountpoint '[ "$2" = "$T/links/workspace/code" ]'
mock runuser 'shift 3; exec "$@"'
{ echo "set -e; U=abc; H=$T/links/config"; sed -n '/^  for path in \/skills /,/^  done$/p' "$init/30-user-setup"; } |
  sed "s| /skills | $T/links/skills |;s| /workspace/| $T/links/workspace/|g;s|\$H\$path|\$H\${path#$T/links}|g" > "$T/link-dirs"
grep -q 'ln -s' "$T/link-dirs"
bash "$T/link-dirs" 2> "$T/output"
grep -q 'workspace/Downloads 里已有文件' "$T/output"
bash "$T/link-dirs" 2>/dev/null
test "$(readlink "$T/links/skills")" = "$T/links/config/skills"
test "$(readlink "$T/links/workspace/Desktop")" = "$T/links/config/workspace/Desktop"
test -d "$T/links/config/workspace/Desktop"
test ! -L "$T/links/workspace/code"
test -f "$T/links/workspace/Downloads/keep"
rm "$T/bin/mountpoint" "$T/bin/runuser"

# 历史 printf %q 文件和普通文本应能复用，值不会被 shell 执行。
sed -e "s|/config|$T/config|g;s|/run/desktop|$T/run/desktop|g;s|/etc/machine-id|$T/etc/machine-id|g" \
    -e "s|/var/lib/dbus|$T/dbus|g;s|/sys/devices/virtual/dmi/id|$T/fake-dmi|g" \
    -e "s|/etc/goldcage|$T/etc|g;s|/run/goldcage-hardware|$T/run/hardware|g" \
    -e "s|/usr/local/lib/goldcage|$PWD/desktop/root/usr/local/lib/goldcage|g" "$init/10-identity" > "$T/identity"
printf '%032d\n' 1 > "$T/config/.machine-id"
for key in VENDOR PRODUCT FAMILY VERSION BOARD CHASSIS BIOS_VENDOR BIOS_VERSION BIOS_DATE SERIAL BOARD_SERIAL UUID; do
  printf '%s=%q\n' "$key" 'test value'
done > "$T/config/.identity"
sed -i 's/^PRODUCT=.*/PRODUCT=$(touch "$T\/unexpected")/' "$T/config/.identity"
bash "$T/identity"
test ! -e "$T/unexpected"
grep -Fxq 'test value' "$T/fake-dmi/sys_vendor"
cmp "$T/config/.machine-id" "$T/etc/machine-id"

# 从后台读入主板字段，配置不能被当作脚本，原来的身份和 machine-id 保持不变。
cp "$T/config/.identity" "$T/original"
cat > "$T/etc/hardware.json" <<'JSON'
{"cpuModel":"Test CPU","cpuCores":2,"threadsPerCore":1,"diskModel":"SSD","diskSizeGb":128,
 "boardVendor":"Lab Systems","boardName":"Board $(touch $T/unexpected)","boardSerial":"SN001"}
JSON
for round in 1 2; do
  chmod u+w "$T/etc/machine-id" "$T/dbus/machine-id" "$T/fake-dmi"/*
  bash "$T/identity"
  grep -Fxq 'Lab Systems' "$T/fake-dmi/board_vendor"
  grep -Fxq 'Board $(touch $T/unexpected)' "$T/fake-dmi/board_name"
  grep -Fxq 'SN001' "$T/fake-dmi/board_serial"
  grep -Fq ':rvnLabSystems:' "$T/fake-dmi/modalias"
  test ! -e "$T/unexpected"
  cmp "$T/config/.identity" "$T/original"
  cmp "$T/config/.machine-id" "$T/etc/machine-id"
done
rm "$T/etc/hardware.json"
chmod u+w "$T/etc/machine-id" "$T/dbus/machine-id" "$T/fake-dmi"/*
bash "$T/identity"
grep -Fxq 'test value' "$T/fake-dmi/board_name"
chmod u+w "$T/etc/machine-id" "$T/dbus/machine-id"
echo 'EXTRA=invalid' >> "$T/config/.identity"
expect_error bash "$T/identity"
grep -q '身份文件' "$T/output"

# 测试包自带入口、历史启动器与 Duet 的沙箱标志和参数。
mock id 'echo "${MOCK_UID:-0}"'
# Git Bash 下 NTFS 不保留 .desktop 文件的执行位，记录实际的 chmod 请求。
if [[ "$OSTYPE" = msys* ]]; then
  mock chmod 'if [ "$1" = +x ]; then printf "%s\n" "$@" >> "$T/chmod"; fi; exec /usr/bin/chmod "$@"'
fi
echo 'Exec=chrome --no-sandbox %U' > "$T/apps/google-chrome.desktop"
echo 'Exec="/opt/Claude Desktop" %U' > "$T/apps/claude.desktop"
printf '%s\n' '[Desktop Entry]' 'Name=ChatGPT' 'Exec=chatgpt %U' 'Icon=chatgpt' \
  'MimeType=x-scheme-handler/codex;' > "$T/apps/chatgpt.desktop"
printf '%s\n' '[Desktop Entry]' 'Name=Antigravity App' 'Exec=/opt/Antigravity/antigravity-app --no-sandbox %U' \
  'Icon=antigravity-app' > "$T/apps/antigravity-app.desktop"
echo 'Exec=old --no-sandbox --lang=en-US --force-webrtc-ip-handling-policy=disable_non_proxied_udp' > "$T/config/Desktop/old-Claude.desktop"
sed -e "s|/config|$T/config|g;s|/usr/share/applications|$T/apps|g" "$bin/box-launchers" > "$T/launchers"
MOCK_UID=1000 GDK_SCALE=2 bash "$T/launchers"
grep -q '^Exec="/opt/Claude Desktop" --lang=en-US .*%U' "$T/config/Desktop/claude.desktop"
grep -q -- '--app=https://claude.ai/duet' "$T/config/Desktop/claude-duet.desktop"
for launcher in chatgpt codex-cli antigravity-app antigravity-cli gemini-cli gemini-web claude-update; do
  if [[ "$OSTYPE" = msys* ]]; then
    grep -Fxq "$T/config/Desktop/$launcher.desktop" "$T/chmod"
  else
    test -x "$T/config/Desktop/$launcher.desktop"
  fi
  cmp "$T/config/Desktop/$launcher.desktop" "$T/config/.local/share/applications/$launcher.desktop"
done
grep -Fxq 'Name=Codex (ChatGPT)' "$T/config/Desktop/chatgpt.desktop"
grep -Eq '^Exec=chatgpt .*--force-device-scale-factor=2 .*%U$' "$T/config/Desktop/chatgpt.desktop"
grep -Fxq 'MimeType=x-scheme-handler/codex;' "$T/config/Desktop/chatgpt.desktop"
grep -Fxq 'Icon=chatgpt' "$T/config/Desktop/chatgpt.desktop"
grep -Fxq 'Exec=konsole --workdir /workspace/code -p "LocalTabTitleFormat=Codex CLI" -e /usr/local/bin/codex' "$T/config/Desktop/codex-cli.desktop"
grep -q '^Exec=/opt/Antigravity/antigravity-app .*--force-webrtc-ip-handling-policy=disable_non_proxied_udp .*%U$' "$T/config/Desktop/antigravity-app.desktop"
grep -Fxq 'Exec=konsole --workdir /workspace/code -p "LocalTabTitleFormat=Antigravity CLI" -e /usr/local/bin/agy' "$T/config/Desktop/antigravity-cli.desktop"
grep -Fxq 'Exec=konsole --workdir /workspace/code -p "LocalTabTitleFormat=Gemini CLI" -e /usr/local/bin/gemini' "$T/config/Desktop/gemini-cli.desktop"
grep -q -- '--app=https://gemini.google.com/app$' "$T/config/Desktop/gemini-web.desktop"
grep -Fxq 'Name=Update Apps' "$T/config/Desktop/claude-update.desktop"
if grep -q -- '--no-sandbox' "$T/config/Desktop/"*.desktop; then exit 1; fi
# 软件 WebGL：Electron 应用靠开关，浏览器靠托管策略。
for launcher in claude chatgpt antigravity-app; do
  grep -q '^Exec=.* --enable-unsafe-swiftshader ' "$T/config/Desktop/$launcher.desktop"
done
if grep -q -- '--enable-unsafe-swiftshader' "$T/config/Desktop/google-chrome.desktop"; then exit 1; fi
for policy in opt/chrome chromium; do
  grep -q '"EnableUnsafeSwiftShader": true' "desktop/root/etc/$policy/policies/managed/managed_policies.json"
done

# 用临时网页和用户目录验证缩放、壁纸启动项，以及同名用户文件的保留。
mkdir -p "$T/selkies"/{web,web-fixed}
cp desktop/root/usr/local/share/dpr-snippet.html "$T/selkies/web-fixed/index.html"
echo '{}' > "$T/selkies/web/manifest.json"
for icon in favicon.ico icon.png icon-512.png; do
  echo base > "$T/selkies/web/$icon"
  echo project > "$T/selkies/web-fixed/$icon"
done
echo 'user notes' > "$T/config/Desktop/关于本桌面·免费开源.txt"
mock runuser 'shift 3; export MOCK_UID=1000; exec "$@"'
sed -e "s|/config|$T/config|g;s|/usr/share/selkies|$T/selkies|g;s|/run/s6/container_environment|$T/run|g" \
    "$init/40-desktop" > "$T/desktop"
GDK_SCALE=1 bash "$T/desktop"
grep -Fq '/*dpr*/1/*/dpr*/' "$T/selkies/web-fixed/index.html"
cmp "$T/selkies/web/manifest.json" "$T/selkies/web-fixed/manifest.json"
for icon in favicon.ico icon.png icon-512.png; do
  grep -Fxq project "$T/selkies/web-fixed/$icon"
done
test "$(cat "$T/run/SELKIES_WEB_ROOT")" = "$T/selkies/web-fixed"
grep -Fxq 'user notes' "$T/config/Desktop/关于本桌面·免费开源.txt"
test ! -e "$T/config/.local/share/applications/about-this-desktop.desktop"
grep -Fxq 'Exec=/usr/local/bin/box-wallpaper' "$T/config/.config/autostart/desktop-wallpaper.desktop"

# 首次登录设置项目壁纸，之后不再改动，--force 除外。未设置成功时下次登录重试。
mock sleep 'exit 0'
mock plasma-apply-wallpaperimage 'echo "$1" >> "$T/wall-settings"; [ "$MODE" != wallfail ]'
sed "/^IMG=/s|/usr/share/backgrounds|$PWD/desktop/root/usr/share/backgrounds|" "$bin/box-wallpaper" > "$T/wallpaper"
export XDG_STATE_HOME="$T/state"
expect_error env MODE=wallfail bash "$T/wallpaper"
rm "$T/wall-settings"
MODE=ok bash "$T/wallpaper"
MODE=ok bash "$T/wallpaper"
test "$(grep -c '/mountain-lake.png$' "$T/wall-settings")" = 1
MODE=ok bash "$T/wallpaper" --force
test "$(grep -c '/mountain-lake.png$' "$T/wall-settings")" = 2
unset XDG_STATE_HOME
rm "$T/bin/sleep"

# 替代所有安装和更新命令。失败消息专门带一段敏感信息以验证不会透传。
mock runuser '[ "$1 $2 $3" = "-u abc --" ] || exit 1; shift 3; exec "$@"'
# 使用本地小归档测试两种架构。校验失败或版本不符时，旧程序必须保持原样。
mock dpkg 'echo "$ARCH"'
mock curl '
case "${!#}" in
  */manifests/linux_"$ARCH".json) cat "$T/manifest" ;;
  https://storage.googleapis.com/*) cp "$T/agy.tar.gz" "${@: -2:1}" ;;
  *) exit 1 ;;
esac'
if ! command -v jq >/dev/null; then
  # Git Bash 默认没有 jq，仅为本测试的单行字段提供替身。
  mock jq 'grep -F "\"${2#.}\"" | cut -d\" -f4'
fi
sed "s|^bin=/usr/local/bin$|bin=$T/bin|" "$bin/box-install-agy" > "$T/install-agy"
printf '#!/bin/bash\necho "Antigravity CLI v1.2.3"\n' > "$T/antigravity"
tar -czf "$T/agy.tar.gz" -C "$T" antigravity
sha="$(sha512sum "$T/agy.tar.gz" | cut -d" " -f1)"
for pair in amd64:linux-x64/cli_linux_x64.tar.gz arm64:linux-arm/cli_linux_arm64.tar.gz; do
  export ARCH="${pair%%:*}"
  cat > "$T/manifest" <<EOF
{
  "version": "1.2.3",
  "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.2.3-123/${pair#*:}",
  "sha512": "$sha"
}
EOF
  printf '#!/bin/bash\necho 1.0.0\n' > "$T/bin/agy"
  bash "$T/install-agy"
  cmp "$T/antigravity" "$T/bin/agy"
done
sed -i 's/1\.2\.3/1.2.4/g' "$T/manifest"
expect_error bash "$T/install-agy"
cmp "$T/antigravity" "$T/bin/agy"
echo damaged >> "$T/agy.tar.gz"
expect_error bash "$T/install-agy"
cmp "$T/antigravity" "$T/bin/agy"

mock box-launchers 'exit 0'
mock dpkg-query 'if [ "$MODE" = nochatgpt ] && [ "$3" = chatgpt ]; then exit 1; fi; echo "installed 1.0.0"'
mock apt-get 'echo "$*" >> "$T/apt"; echo sensitive-test-string >&2; [ "$MODE" != aptfail ]'
mock npm '
echo "$*" >> "$T/npm"
echo sensitive-test-string >&2
[ "$HOME" = /root ] && [ "$MODE" != npmfail ]'
mock codex '
[ "$1" = --version ] && [ "$HOME" = "$T/config" ] || exit 1
if [ "$MODE" = codexbroken ]; then echo sensitive-test-string; exit 0; fi
echo "codex-cli 0.180.0"'
mock gemini '
[ "$1" = --version ] && [ "$HOME" = "$T/config" ] || exit 1
[ "$MODE" != geminibroken ] || exit 1
echo "0.74.1"'
mock box-install-agy 'echo check >> "$T/agy-check"; [ "$MODE" != agyfail ]'
mock curl '
while [ "$1" != "-o" ]; do shift; done
cp "$T/installer" "$2"
echo sensitive-test-string >&2
[ "$MODE" != partial ]'
cat > "$T/installer" <<'INSTALL'
touch "$T/executed"
[ "$MODE" != missing ] || exit 0
cp "$T/bin/claude" "$HOME/.local/bin/claude"
chmod +x "$HOME/.local/bin/claude"
INSTALL
mock claude '
if [ "$1" = --version ]; then echo "1.2.3 (Claude Code)"; exit 0; fi
echo "$*" >> "$T/claude-updates"
echo sensitive-test-string >&2
[ "$MODE" != clifail ]'
sed -e "s|/config|$T/config|g;s|/etc/|$T/etc/|g;s|/tmp/claude-install|$T/claude-install|g" \
    -e "s|/usr/local/bin/|$T/bin/|g" \
    "$bin/box-update" > "$T/update"
mkdir -p "$T/etc/opt/chrome/policies/managed" "$T/etc/chromium/policies/managed"
cp desktop/root/etc/opt/chrome/policies/managed/managed_policies.json "$T/etc/opt/chrome/policies/managed/"
cp desktop/root/etc/chromium/policies/managed/managed_policies.json "$T/etc/chromium/policies/managed/"
expect_error env MODE=partial bash "$T/update" --ensure-cli
test ! -e "$T/executed"
expect_error env MODE=missing bash "$T/update" --ensure-cli
MODE=ok bash "$T/update" --ensure-cli
# 已经装好时不重复下载；文件损坏时自动重新安装
rm "$T/executed"
MODE=ok bash "$T/update" --ensure-cli
test ! -e "$T/executed"
printf 'broken' > "$T/config/.local/bin/claude"
chmod +x "$T/config/.local/bin/claude"
MODE=ok bash "$T/update" --ensure-cli
test -e "$T/executed"
"$T/config/.local/bin/claude" --version | grep -q '^1.2.3'
test ! -e "$T/apt"
test ! -e "$T/npm"
test ! -e "$T/agy-check"
expect_error env MODE=nochatgpt bash "$T/update"
grep -q 'ChatGPT' "$T/output"
expect_error env MODE=aptfail bash "$T/update"
grep -q 'APT::Update::Error-Mode=any' "$T/apt"
expect_error env MODE=npmfail bash "$T/update"
grep -q 'Codex CLI' "$T/output"
grep -Fxq update "$T/claude-updates"
expect_error env MODE=codexbroken bash "$T/update" --quiet
grep -q 'Codex CLI' "$T/output"
expect_error env MODE=geminibroken bash "$T/update" --quiet
grep -q 'Gemini CLI' "$T/output"
expect_error env MODE=agyfail bash "$T/update" --quiet
grep -q 'Antigravity CLI' "$T/output"
expect_error env MODE=clifail bash "$T/update" --quiet
grep -q 'Claude Code CLI' "$T/output"
grep -q -- '--only-upgrade .*chatgpt .*antigravity-app' "$T/apt"
grep -q -- '--prefix /usr/local .*--ignore-scripts .*--include=optional .*@openai/codex@latest' "$T/npm"
grep -q -- '--prefix /usr/local .*--ignore-scripts .*--include=optional .*@google/gemini-cli@latest' "$T/npm"
MODE=ok bash "$T/update" > "$T/output" 2>&1
grep -q 'Codex CLI .*0.180.0' "$T/output"
grep -q 'Gemini CLI .*0.74.1' "$T/output"
grep -q 'Antigravity CLI' "$T/output"
MODE=ok bash "$T/update" --quiet > "$T/output" 2>&1
test ! -s "$T/output"
# 更新不改写浏览器托管策略，软件 WebGL 等设置保持有效
for policy in opt/chrome chromium; do
  cmp "desktop/root/etc/$policy/policies/managed/managed_policies.json" "$T/etc/$policy/policies/managed/managed_policies.json"
done
echo "Desktop script checks passed."
