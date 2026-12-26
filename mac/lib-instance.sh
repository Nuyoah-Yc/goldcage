#!/bin/bash
# 多开与每套独立身份（被 mac/*.command 调用：source mac/lib-instance.sh）。兼容 macOS 自带的 bash 3.2。
#
# 实例：
#   default    项目根目录的 .env + proxy/sing-box.json，compose 项目名 goldcage
#   <名字>     instances/<名字>/.env + instances/<名字>/sing-box.json，compose 项目名 goldcage-<名字>
# 每套有自己的端口、数据卷（登录状态彼此独立，可以登录不同账号）、主机名、硬件身份和上游代理配置。

INSTANCES_DIR="instances"
DEFAULT_DESKTOP_IMAGE="goldcage-desktop:3"
# shellcheck source=lib-dirs.sh
. mac/lib-dirs.sh   # get_env / set_env / setup_dirs，都作用于 $ENV_FILE

fail() { echo; echo "✗ $*"; [ -t 0 ] && [ "${NO_PAUSE:-0}" != 1 ] && { echo "按回车关闭"; read -r; }; exit 1; }

instance_list() {
  echo default
  local d
  for d in "$INSTANCES_DIR"/*/; do [ -f "${d}.env" ] && basename "$d"; done 2>/dev/null
}

# 切换到某个实例：设置 INSTANCE / ENV_FILE / PROJECT
instance_use() {
  INSTANCE="$1"
  USE_DMI=0
  if [ "$INSTANCE" = default ]; then ENV_FILE=".env"; PROJECT="goldcage"
  else ENV_FILE="$INSTANCES_DIR/$INSTANCE/.env"; PROJECT="goldcage-$INSTANCE"; fi
  [ -f "$ENV_FILE" ] || { echo "找不到实例 $INSTANCE 的配置：$ENV_FILE"; return 1; }
}

# Compose 项目名固定。另一份检出目录可能用了相同的名字，不能接管或停止它。
verify_project() {
  local roots root here
  here="$(pwd -P)" || return 1
  roots="$(docker ps -a --filter "label=com.docker.compose.project=$PROJECT" \
    --format '{{.Label "com.docker.compose.project.working_dir"}}')" || return 1
  while IFS= read -r root; do
    [ -n "$root" ] || continue
    if [ "$root" != "$here" ] && [ "$root" != "$PWD" ]; then
      echo "项目 $PROJECT 的容器来自其他目录（$root），请在原目录管理。" >&2
      return 1
    fi
  done <<< "$roots"
}

# Linux 入口也复用此函数。平台默认值排在用户覆盖文件之前。
dc() (
  local files=(-f compose.yaml) override
  case "$1" in stop|down|up|start|restart|exec) verify_project || return 1 ;; esac
  if [ "${USE_LINUX_ENGINE:-0}" = 1 ]; then files+=(-f linux/compose.linux.yaml); fi
  for override in compose.override.yaml compose.override.yml; do
    [ -f "$override" ] || continue
    # 旧版本把 DMI 文件复制到这里。忽略文件头注释，避免重复加载。
    if ! cmp -s <(sed '/^#/d' "$override") <(sed '/^#/d' compose.dmi.yaml); then
      files+=(-f "$override")
    fi
    break
  done
  if [ "$USE_DMI" = 1 ]; then files+=(-f compose.dmi.yaml); fi
  # 终端里的同名变量不能让实例串用密码或共享目录。
  unset DESKTOP_USER DESKTOP_PASSWORD SKILLS_DIR DESKTOP_DIR DOWNLOADS_DIR CODE_DIR
  unset DATA_DIR DATA_VOLUME DESKTOP_PORT DESKTOP_BIND DESKTOP_HTTPS_PORT DESKTOP_ALLOWED_ORIGINS
  unset BOX_HOSTNAME SINGBOX_CONFIG BOX_TZ BOX_SCALE UI_TITLE MEM_LIMIT PROXY_URL
  unset COMPOSE_PROFILES MIHOMO_SECRET HOST_PROXY_PORT MIHOMO_PANEL_PORT MIHOMO_DASHBOARD_PORT
  unset SELKIES_USE_CSS_SCALING SELKIES_MICROPHONE_ON_START SELKIES_WEBCAM_ON_START
  case "$1" in
    stop|down|ps|config|exec)
      # 这些命令不会创建容器。允许旧配置在首次升级前停止和检查，不写回占位值。
      [ -n "$(get_env DESKTOP_PASSWORD)" ] || export DESKTOP_PASSWORD=unused-for-readonly
      [ -n "$(get_env BOX_HOSTNAME)" ] || export BOX_HOSTNAME=desktop
      ;;
  esac
  docker compose -p "$PROJECT" --env-file "$ENV_FILE" "${files[@]}" "$@"
)

# 本机浏览器始终访问回环地址。只有实例配置明确指定时才向其他设备发布。
read_bindings() {
  local port
  BIND_ADDRESS="$(get_env DESKTOP_BIND)"; BIND_ADDRESS="${BIND_ADDRESS:-127.0.0.1}"
  HTTPS_PORT="$(get_env DESKTOP_HTTPS_PORT)"
  port="$(get_env DESKTOP_PORT)"; port="${port:-3000}"
  [[ "$port" =~ ^[1-9][0-9]{0,4}$ ]] && [ "$port" -le 65535 ] \
    || fail "$ENV_FILE 中 DESKTOP_PORT 必须在 1 到 65535 之间"
  case "$BIND_ADDRESS" in
    127.0.0.1|0.0.0.0) ;;
    *) fail "$ENV_FILE 中 DESKTOP_BIND 只能是 127.0.0.1 或 0.0.0.0" ;;
  esac
  if [ -n "$HTTPS_PORT" ]; then
    [[ "$HTTPS_PORT" =~ ^[1-9][0-9]{0,4}$ ]] && [ "$HTTPS_PORT" -le 65535 ] \
      || fail "$ENV_FILE 中 DESKTOP_HTTPS_PORT 必须在 1 到 65535 之间"
    [ "$HTTPS_PORT" != "$port" ] || fail "$ENV_FILE 中 HTTP 和 HTTPS 端口不能相同"
  fi
}

read_credentials() {
  local LC_ALL=C
  read_bindings
  LOGIN_USER="$(get_env DESKTOP_USER)"; LOGIN_USER="${LOGIN_USER:-desktop}"
  LOGIN_PASSWORD="$(get_env DESKTOP_PASSWORD)"
  [[ "$LOGIN_USER" =~ ^[A-Za-z0-9._-]+$ ]] || fail "$ENV_FILE 中 DESKTOP_USER 格式不正确"
  if [ -n "$LOGIN_PASSWORD" ]; then
    [[ "$LOGIN_PASSWORD" =~ ^[A-Za-z0-9._~-]{16,}$ ]] || fail "$ENV_FILE 中 DESKTOP_PASSWORD 至少需要 16 位，只可用英文字母、数字及 . _ ~ -"
  fi
}

ensure_credentials() {
  local generated=0
  read_credentials
  chmod 600 "$ENV_FILE" || fail "无法限制 $ENV_FILE 的访问权限"
  if [ -z "$LOGIN_PASSWORD" ]; then
    LOGIN_PASSWORD="$(openssl rand -hex 24)" || fail "无法生成桌面密码，请检查 openssl"
    [[ "$LOGIN_PASSWORD" =~ ^[a-f0-9]{48}$ ]] || fail "桌面密码生成失败"
    set_env DESKTOP_PASSWORD "$LOGIN_PASSWORD"
    generated=1
  fi
  echo "桌面用户名：$LOGIN_USER，密码保存在 $ENV_FILE 的 DESKTOP_PASSWORD 中。"
  if [ "$generated" = 1 ] && [ -t 1 ]; then
    printf '首次生成的桌面密码：%s（请妥善保存，勿分享截图）\n' "$LOGIN_PASSWORD"
  fi
}

# ---------- 内置 Mihomo ----------

mihomo_enabled() { [[ ",$(get_env COMPOSE_PROFILES)," == *,mihomo,* ]]; }

# 管理密钥为空时自动生成；太短时 Mihomo 容器会反复重启，提前说明
ensure_mihomo_secret() {
  local secret
  secret="$(get_env MIHOMO_SECRET)"
  if [ -z "$secret" ]; then
    secret="$(openssl rand -hex 24)" || fail "无法生成订阅管理密钥"
    set_env MIHOMO_SECRET "$secret"
  fi
  [ "${#secret}" -ge 24 ] || fail "MIHOMO_SECRET 至少需要 24 个字符"
}

# 桌面的流量都经过它，没就绪时不能当作启动成功
start_mihomo() {
  local panel
  dc up -d --wait --wait-timeout 120 mihomo || fail "Mihomo 启动失败"
  panel="$(get_env MIHOMO_PANEL_PORT)"
  echo "订阅管理：http://127.0.0.1:${panel:-9091}/ （用户 admin，密钥见 $ENV_FILE 的 MIHOMO_SECRET）"
}

port_of() { ( instance_use "$1" >/dev/null 2>&1 && p="$(get_env DESKTOP_PORT)" && echo "${p:-3000}" ); }

# 选择实例：参数里给了就用参数；只有一套时直接用；否则列出来让用户选。ALLOW_ALL=1 时多一个"全部"。
# 结果放在 PICKED（实例名或 all）
instance_pick() {
  local arg="${1:-}" names=() n i ans name
  if [ -n "$arg" ]; then PICKED="$arg"; return 0; fi
  for name in $(instance_list); do names+=("$name"); done
  n=${#names[@]}
  if [ "$n" -le 1 ]; then PICKED=default; return 0; fi
  echo
  echo "【选择实例】"
  for ((i = 0; i < n; i++)); do printf '  %d) %-14s http://127.0.0.1:%s\n' $((i + 1)) "${names[$i]}" "$(port_of "${names[$i]}")"; done
  [ "${ALLOW_ALL:-0}" = 1 ] && echo "  a) 全部"
  read -r -p "  请输入编号（直接回车选 1）：" ans
  ans="${ans:-1}"
  if [ "${ALLOW_ALL:-0}" = 1 ] && [[ "$ans" == [aA] ]]; then PICKED=all; return 0; fi
  if [[ "$ans" =~ ^[0-9]+$ ]] && [ "$ans" -ge 1 ] && [ "$ans" -le "$n" ]; then PICKED="${names[$((ans - 1))]}"; return 0; fi
  fail "无效的编号：$ans"
}

# ---------- 身份 ----------

# 像真实 Linux 电脑的主机名：常见英文名 + 常见后缀，例如 maya-desktop。不用 box-3f9a 这种一眼可识别的格式。
gen_hostname() {
  local names=(alex amy andrew anna ben beth brian carlos chris claire daniel david diana emily emma eric ethan
    grace hannah henry isaac jack james jason jen jenny jessica john jordan josh julia kate kevin kyle laura leo
    linda lucas luke maria mark matt maya megan michael mike nate nick nina noah olivia omar paul peter rachel
    ryan sam sara sean sophia steve tom tony tyler victor will zoe aaron adam alan amber angela ashley austin
    blake brandon caleb cameron chloe cody colin dan derek dylan elena eli evan felix frank gavin hailey ian
    ivan jake jared jeff joel kai karen leah lily logan mason max mia nathan owen quinn ray riley rob ruby
    scott seth simon tara theo tim tina wes xavier yuri zack)
  local suf=(desktop desktop desktop pc pc workstation linux debian dev home office tower)
  local n="${names[$((RANDOM % ${#names[@]}))]}"
  if [ $((RANDOM % 10)) -eq 0 ]; then printf '%s\n' "$n"
  else printf '%s-%s\n' "$n" "${suf[$((RANDOM % ${#suf[@]}))]}"; fi
}

# 旧版本 .env.example / compose 的固定默认值：碰到就当成没设置，重新生成
is_old_default_hostname() { case "$1" in ""|debian-desktop) return 0 ;; esac; return 1; }

# 只读解析数据卷名，供启动和重建前检查共用。
volume_name() {
  local v
  v="$(get_env DATA_VOLUME)"
  if [ -n "$v" ]; then echo "$v"
  elif [ "$INSTANCE" != default ]; then echo "desktop-${INSTANCE}_config"
  elif docker volume inspect claudebox-home >/dev/null 2>&1; then echo claudebox-home
  else echo desktop_config; fi
}

# 初始化主机名不依赖 Docker，Linux 的 init 也可单独调用。
ensure_hostname() {
  local h
  h="$(get_env BOX_HOSTNAME)"
  if is_old_default_hostname "$h"; then
    h="$(gen_hostname)"; set_env BOX_HOSTNAME "$h"
    echo "  已为实例 $INSTANCE 生成主机名：$h"
  fi
}

ensure_identity() {
  ensure_hostname
  # 确认旧卷是否存在需要 Docker，只在实际部署时补齐。
  if [ -z "$(get_env DATA_VOLUME)" ]; then set_env DATA_VOLUME "$(volume_name)"; fi
}

# ---------- 新建实例 ----------

port_in_use() {
  local p="$1" i
  for i in $(instance_list); do
    [ "$(port_of "$i")" = "$p" ] && return 0
    (instance_use "$i" >/dev/null 2>&1 && [ "$(get_env DESKTOP_HTTPS_PORT)" = "$p" ]) && return 0
  done
  lsof -nP -iTCP:"$p" -sTCP:LISTEN >/dev/null 2>&1
}

free_port() { local p=3100; while port_in_use "$p"; do p=$((p + 1)); done; echo "$p"; }

new_instance() {
  local name="$1" dir base_env base_sb port cur
  [[ "$name" =~ ^[a-z0-9][a-z0-9-]{0,19}$ ]] || fail "实例名只能用小写字母、数字和连字符，最多 20 个字符：$name"
  case "$name" in default|all) fail "$name 是保留名字，请换一个" ;; esac
  dir="$INSTANCES_DIR/$name"
  [ ! -e "$dir" ] || fail "实例 $name 已经存在：$dir"

  base_env=".env"; [ -f "$base_env" ] || base_env=".env.example"
  base_sb="proxy/sing-box.json"
  # 指向内置 Mihomo 的配置只在原来那套里可用，新实例从普通模板开始
  if [ ! -f "$base_sb" ] || grep -Eq '"server"[[:space:]]*:[[:space:]]*"mihomo"' "$base_sb"; then base_sb="proxy/sing-box.json.example"; fi
  (umask 077; mkdir -p "$dir") || fail "无法创建 $dir"
  # 只沿用通用设置，避免把默认实例的登录凭据、数据或宿主机目录带入新实例。
  ( umask 077
    awk '/^(BOX_TZ|BOX_LANG|BOX_SCALE|MEM_LIMIT|UI_TITLE|SELKIES_USE_CSS_SCALING|DESKTOP_IMAGE|DESKTOP_USER)=/' \
      "$base_env" > "$dir/.env" && cp "$base_sb" "$dir/sing-box.json"
  ) || fail "创建实例 $name 的配置失败"

  instance_use "$name" || fail "实例配置创建失败"
  port="$(free_port)"
  set_env DESKTOP_PORT "$port"
  set_env DESKTOP_BIND 127.0.0.1
  set_env DESKTOP_HTTPS_PORT ""
  set_env BOX_HOSTNAME "$(gen_hostname)"
  set_env DATA_VOLUME "desktop-${name}_config"
  set_env SINGBOX_CONFIG "./$dir/sing-box.json"
  set_env DATA_DIR ""      # 数据放在这套自己的 Docker 数据卷里
  ensure_credentials

  local cur_host def
  cur_host="$(sed -nE '/"outbounds"/,/\}/ s/.*"server": "([^"]*)".*/\1/p' "$dir/sing-box.json" | head -n1)"
  cur="$(sed -nE 's/.*"server_port": ([0-9]+).*/\1/p' "$dir/sing-box.json" | head -n1)"
  def="${cur:-7890}"
  if [ -n "$cur_host" ] && [ "$cur_host" != host.docker.internal ]; then def="${cur_host}:${def}"; fi
  echo
  echo "【实例 $name 的上游代理】"
  echo "  这套桌面的全部流量会经这个代理出去。不同实例可以用不同的代理（不同的出口）。"
  ask_proxy "$dir/sing-box.json" "$def"

  echo
  echo "  已创建实例 ${name}：端口 ${port}，主机名 $(get_env BOX_HOSTNAME)，数据卷 $(get_env DATA_VOLUME)"
  echo "  宿主机共享目录默认关闭；如需共享，请编辑 $dir/.env。"
  echo "  提示：每多开一套，建议在 Docker Desktop 里多分配 4–6 GB 内存，并按需调低 $dir/.env 里的 MEM_LIMIT。"
}

# ---------- 启动 ----------

ensure_docker() {
  if ! docker info >/dev/null 2>&1; then
    echo "正在启动 Docker Desktop..."
    open -a Docker
    local _
    for _ in $(seq 1 60); do docker info >/dev/null 2>&1 && break; sleep 2; done
  fi
  docker info >/dev/null 2>&1 || fail "Docker 没有启动成功，请手动打开 Docker Desktop 后重试"
}

# 询问上游代理，写进 <sing-box.json> 的出站和当前 $ENV_FILE 的 PROXY_URL（构建镜像时用）。
# 代理软件在这台 Mac 上只填端口；在局域网另一台电脑上填 IP:端口。填完从 Mac 这一侧试连一次。
# 用法：ask_proxy <sing-box.json> <回车时的默认值，例如 7890 或 192.168.1.10:7890>；结果说明放在 PROXY_SHOWN
ask_proxy() {
  local sb="$1" def="$2" ans yn host port test_host code
  echo "  代理软件装在这台 Mac 上：只填端口，例如 7890"
  echo "  代理在局域网另一台电脑上：填 IP:端口，例如 192.168.1.10:7890（那台电脑的代理要开启「允许局域网连接」）"
  while true; do
    read -r -p "  请输入代理（直接回车用 ${def}）：" ans || fail "没有读到输入，请双击 mac/start.command 运行"
    ans="${ans:-$def}"; ans="${ans// /}"; ans="${ans#*://}"; ans="${ans%/}"
    if [[ "$ans" =~ ^[0-9]{1,5}$ ]]; then
      host=host.docker.internal; port="$ans"
    elif [[ "$ans" =~ ^([A-Za-z0-9.-]+):([0-9]{1,5})$ ]]; then
      host="${BASH_REMATCH[1]}"; port="${BASH_REMATCH[2]}"
    else
      echo "  ✗ 格式不对：只填端口（7890），或者填 IP:端口（192.168.1.10:7890）"; continue
    fi
    if [ "$port" -lt 1 ] || [ "$port" -gt 65535 ]; then echo "  ✗ 端口要在 1 到 65535 之间"; continue; fi
    # 容器里的 127.0.0.1 是容器自己，本机代理要经 host.docker.internal 访问
    case "$host" in localhost|127.0.0.1) host=host.docker.internal ;; esac
    test_host="$host"; [ "$host" = host.docker.internal ] && test_host=127.0.0.1
    printf '  正在测试代理...'
    code="$(curl -s -o /dev/null -m 8 -w '%{http_code}' --socks5-hostname "${test_host}:${port}" https://www.gstatic.com/generate_204 2>/dev/null)"
    if [ "$code" = 204 ]; then echo " 可以连通"; break; fi
    echo " 连不通"
    read -r -p "  请确认代理软件开着、端口没填错。直接回车重新填写，输入 y 仍然使用这个地址：" yn || fail "没有读到输入，请双击 mac/start.command 运行"
    case "$yn" in [yY]*) break ;; esac
  done
  # 只改出站那一段的 server（DNS 那段也有一个 server，不能动）
  sed -i '' -E "/\"outbounds\"/,/\}/ s/\"server\": \"[^\"]*\"/\"server\": \"${host}\"/" "$sb"
  sed -i '' -E "s/\"server_port\": [0-9]+/\"server_port\": ${port}/" "$sb"
  set_env PROXY_URL "http://${host}:${port}"
  if [ "$host" = host.docker.internal ]; then PROXY_SHOWN="本机端口 ${port}"; else PROXY_SHOWN="${host}:${port}"; fi
}

# 首次克隆仓库时：从模板生成默认实例的配置，并询问上游代理
first_run_default() {
  if [ ! -f .env ] && [ -f .env.example ]; then
    cp .env.example .env
    chmod 600 .env
  fi
  if [ ! -f proxy/sing-box.json ] && [ -z "$(ENV_FILE=.env; get_env SINGBOX_CONFIG)" ] && (ENV_FILE=.env; mihomo_enabled); then
    # 使用内置 Mihomo 时流量必须先到它那里，不询问宿主机代理
    cp proxy/sing-box.mihomo.json.example proxy/sing-box.json && chmod 644 proxy/sing-box.json || fail "无法创建内置 Mihomo 的网关配置"
  elif [ ! -f proxy/sing-box.json ] && [ -f proxy/sing-box.json.example ]; then
    # 先写到临时文件，填完才放到位：中途关掉窗口的话，下次还会重新询问
    local tmp; tmp="$(mktemp)"
    cp proxy/sing-box.json.example "$tmp"
    echo
    echo "【首次配置：上游代理】"
    echo "  容器的全部流量会经 sing-box 透明网关转发到这个代理，它要同时支持 SOCKS5 和 HTTP（混合端口）。"
    ask_proxy "$tmp" 7890
    chmod 644 "$tmp"
    mv "$tmp" proxy/sing-box.json
    echo "  已写入上游代理：${PROXY_SHOWN}"
  fi
}

# test 返回 1 仅表示目录不存在；镜像或 Docker 异常不能当作无需覆盖。
apply_dmi_override() {
  local status
  USE_DMI=0
  if docker run --rm --network none --entrypoint test "$1" -d /sys/devices/virtual/dmi/id; then
    USE_DMI=1
  else
    status=$?
    [ "$status" = 1 ] || { echo "DMI 检查失败（Docker 返回 $status）" >&2; return 1; }
  fi
}

# 项目改名前（ClaudeBox）的默认实例，容器属于 compose 项目 claudebox。启动新项目前先移除旧容器，
# 否则两套会抢同一个端口。数据卷是 external 的，不会被删除。
legacy_running() { [ "$INSTANCE" = default ] && [ -n "$(docker ps -aq --filter label=com.docker.compose.project=claudebox 2>/dev/null)" ]; }
legacy_down() {
  if legacy_running; then
    echo "  发现改名前的旧容器（项目 claudebox），先移除（数据卷保留）..."
    PROJECT=claudebox dc down
  fi
}

# 用独立窗口打开桌面（NO_BROWSER=1 时不打开）
open_desktop() {
  [ "${NO_BROWSER:-0}" = 1 ] && return 0
  if [ -d "/Applications/Google Chrome.app" ]; then open -na "Google Chrome" --args "--app=http://127.0.0.1:$1"
  else open "http://127.0.0.1:$1"; fi
}

# 核对本项目实际运行的桌面、网关和绑定地址。主机只发匿名请求，密码只经
# Docker 的标准输入交给目标容器里的 curl，不出现在命令行或浏览器 URL 中。
desktop_ready() {
  local port="$1" expected="${2:-}" desktop net mode http expected_https=""
  desktop="$(dc ps --status running -q desktop 2>/dev/null)" && [ -n "$desktop" ] || return 1
  [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$desktop" 2>/dev/null)" = healthy ] || return 1
  net="$(dc ps --status running -q net 2>/dev/null)" && [ -n "$net" ] || return 1
  net="$(docker inspect -f '{{if .State.Health}}{{if eq .State.Health.Status "healthy"}}{{.Id}}{{end}}{{end}}' "$net" 2>/dev/null)" && [ -n "$net" ] || return 1
  # 关闭 HTTPS 后也要检查旧映射是否已撤销。
  if [ -n "$HTTPS_PORT" ]; then expected_https="$BIND_ADDRESS:$HTTPS_PORT"; fi
  [ "$(docker port "$net" 3000/tcp 2>/dev/null)" = "$BIND_ADDRESS:$port" ] || return 2
  [ "$(docker port "$net" 3001/tcp 2>/dev/null)" = "$expected_https" ] || return 2
  mode="$(docker inspect -f '{{.HostConfig.NetworkMode}}' "$desktop" 2>/dev/null)" || return 1
  [ "$mode" = "container:$net" ] || return 1
  if [ -n "$expected" ]; then
    [ "$(docker inspect -f '{{.Image}}' "$desktop" 2>/dev/null)" = "$expected" ] || return 1
  fi
  curl -q --noproxy '*' -s -m 3 -D - -o /dev/null "http://127.0.0.1:$port/" |
    awk 'NR == 1 && $2 == 401 { denied=1 }
         tolower($0) ~ /^www-authenticate:[[:space:]]*basic[[:space:]]/ { basic=1 }
         END { exit !(denied && basic) }' || return 1
  http="$(printf 'user = "%s:%s"\n' "$LOGIN_USER" "$LOGIN_PASSWORD" |
    docker exec -i "$desktop" curl -q --config - --noproxy '*' -s -m 3 -o /dev/null \
      -w '%{http_code}' http://127.0.0.1:3000/ 2>/dev/null)" || return 1
  [ "$http" = 200 ]
}

# 桌面共用网关的网络。网关单独重启过（如异常退出后被 Docker 拉起），桌面仍连着失效的旧网络，
# 而 compose up 看到两个容器都在运行，不会处理，需要重启桌面。
reattach_desktop() {
  local net desktop net_at desktop_at
  net="$(dc ps --status running -q net 2>/dev/null)" && [ -n "$net" ] || return 0
  desktop="$(dc ps --status running -q desktop 2>/dev/null)" && [ -n "$desktop" ] || return 0
  net_at="$(docker inspect -f '{{.State.StartedAt}}' "$net" 2>/dev/null)" || return 0
  desktop_at="$(docker inspect -f '{{.State.StartedAt}}' "$desktop" 2>/dev/null)" || return 0
  # 只比较到秒，格式固定，可以按文字比较先后
  [[ "${net_at:0:19}" > "${desktop_at:0:19}" ]] || return 0
  echo "网关单独重启过，正在重启桌面以恢复网络..."
  dc restart desktop || fail "桌面重启失败，请检查上面的 Docker 报错"
}

wait_desktop() {
  local start=$SECONDS
  while [ $((SECONDS - start)) -lt "$2" ]; do
    desktop_ready "$1" "${3:-}" && return 0
    if [ "$?" = 2 ]; then
      echo "端口映射异常，请核对 $ENV_FILE 中的 DESKTOP_BIND、DESKTOP_PORT、DESKTOP_HTTPS_PORT 和 Compose 覆盖文件。" >&2
      return 2
    fi
    sleep 2
  done
  return 1
}

start_instance() {
  local port img image_id
  instance_use "$1" || fail "没有这个实例：$1"
  port="$(get_env DESKTOP_PORT)"; port="${port:-3000}"
  echo
  echo "======== 实例 $INSTANCE ========"
  verify_project || fail "无法确认实例 $INSTANCE 的归属"
  ensure_credentials
  img="$(get_env DESKTOP_IMAGE)"; img="${img:-$DEFAULT_DESKTOP_IMAGE}"
  image_id="$(docker image inspect -f '{{.Id}}' "$img" 2>/dev/null)" || image_id=""
  # 旧版本镜像或免密桌面交给 compose up 更新。使用内置 Mihomo 时也走完整流程，确认它就绪。
  if [ -n "$image_id" ] && ! mihomo_enabled && desktop_ready "$port" "$image_id"; then
    echo "实例 $INSTANCE 已在运行，正在打开桌面...（改过 $ENV_FILE 的话，先运行 stop.command 再启动才会生效）"
    open_desktop "$port"
    return 0
  fi
  setup_dirs
  ensure_identity
  # 平时直接用本机已有的镜像启动，不检查更新（更新镜像请双击 mac/rebuild.command）；只有第一次没有镜像时才构建
  if [ -z "$image_id" ]; then
    echo "第一次运行要下载并构建桌面镜像（约占 13 GB 磁盘），通常需要 10–30 分钟，网速慢时更久，请不要关闭这个窗口。"
    dc build || fail "镜像构建失败，请根据上面的报错排查，或附上这段输出到项目 Issue 反馈"
    image_id="$(docker image inspect -f '{{.Id}}' "$img")" || fail "找不到构建后的镜像 $img"
  fi
  apply_dmi_override "$img" || fail "无法检查 DMI，已取消启动"
  docker volume create "$(get_env DATA_VOLUME)" >/dev/null || fail "无法创建数据卷"
  legacy_down || fail "清理旧版容器失败"
  if mihomo_enabled; then ensure_mihomo_secret; start_mihomo; fi
  dc up -d || fail "启动失败，请根据上面的报错排查，或附上这段输出到项目 Issue 反馈"
  reattach_desktop
  echo "等待桌面和登录验证就绪，首次安装可能需要几分钟..."
  wait_desktop "$port" 300 "$image_id" || {
    [ "$?" = 2 ] && fail "实例 $INSTANCE 端口映射不符合配置，未打开桌面"
    fail "实例 $INSTANCE 等待超时，请检查容器日志、端口 $port 和 $ENV_FILE 中的登录设置"
  }
  open_desktop "$port"
  echo "实例 $INSTANCE 已启动：http://127.0.0.1:$port"
}

# ---------- 桌面图标 ----------
# 第一次启动成功后，在桌面放一个「GoldCage 金丝笼」小程序，双击直接用 Chrome 的独立窗口打开桌面网页
# （Docker Desktop 开机自启、容器常驻后台，所以不经过脚本）。端口变了会自动更新；
# 用户自己删掉后不再放回（默认实例的 .env 里记 DESKTOP_SHORTCUT=1）。
# shellcheck disable=SC2016  # 生成的小程序里 $URL 要原样保留
desktop_app_script() {
  printf '%s\n' '#!/bin/bash' \
    '# GoldCage 桌面图标（由 mac/start.command 生成）：直接用独立窗口打开 GoldCage 桌面' \
    "URL='$1'" \
    'if [ -d "/Applications/Google Chrome.app" ]; then open -na "Google Chrome" --args "--app=$URL"' \
    'else open "$URL"; fi'
}

refresh_desktop_icon() {
  local app="$1" icon="$1/Contents/Resources/GoldCage.icns" src=docs/assets/avatar.png
  [ -f "$src" ] || return 0
  if [ ! -s "$icon" ] || [ "$src" -nt "$icon" ]; then
    sips -s format icns "$src" --out "$icon" >/dev/null 2>&1 && touch "$app" || true
  fi
}

ensure_desktop_app() {
  local app="$HOME/Desktop/GoldCage 金丝笼.app" exe port want saved="$ENV_FILE" isnew=1
  [ -d "$HOME/Desktop" ] || return 0
  exe="$app/Contents/MacOS/GoldCage"
  ENV_FILE=.env
  port="$(get_env DESKTOP_PORT)"
  want="$(desktop_app_script "http://127.0.0.1:${port:-3000}")"
  if [ -d "$app" ]; then
    isnew=0
    if [ "$(cat "$exe" 2>/dev/null)" = "$want" ]; then
      refresh_desktop_icon "$app"
      ENV_FILE="$saved"; return 0
    fi
  elif [ -n "$(get_env DESKTOP_SHORTCUT)" ]; then
    ENV_FILE="$saved"; return 0
  fi
  rm -rf "$app"
  if ! mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"; then ENV_FILE="$saved"; return 0; fi
  cat > "$app/Contents/Info.plist" <<'EOS'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>GoldCage</string>
  <key>CFBundleDisplayName</key><string>GoldCage 金丝笼</string>
  <key>CFBundleIdentifier</key><string>local.goldcage.launcher</string>
  <key>CFBundleExecutable</key><string>GoldCage</string>
  <key>CFBundleIconFile</key><string>GoldCage</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>LSUIElement</key><true/>
</dict>
</plist>
EOS
  printf '%s\n' "$want" > "$exe"
  chmod 755 "$exe"
  refresh_desktop_icon "$app"
  set_env DESKTOP_SHORTCUT 1
  ENV_FILE="$saved"
  if [ "$isnew" = 1 ]; then echo "已在桌面放了「GoldCage 金丝笼」图标，以后双击它就能直接打开。"; fi
  return 0
}
