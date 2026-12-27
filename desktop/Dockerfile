# GoldCage 桌面镜像：Ubuntu 26.04 LTS + KDE Plasma 桌面（Selkies 串流，浏览器访问）
# 预装：Claude、ChatGPT（含 Codex）、Antigravity、Codex / Gemini / Antigravity CLI、Chrome、
#       中文字体、fcitx5（已安装，默认不启动）、gnome-keyring（保存 Claude 登录状态）、ssh 客户端、keysync 输入法模块
ARG BASE_IMAGE=lscr.io/linuxserver/webtop:ubuntu-kde@sha256:f7c0e2b2b44e75a63bf3779d9b72db6b5995bc8f555978c458e122778281f90d

# --- 编译 keysync GTK 输入法模块（防丢字，原理见 keysync/im-keysync.c 开头注释）---
# 用同一个底座编译，保证和运行时的 GTK 版本一致；编译工具只留在这一阶段，不进最终镜像
FROM ${BASE_IMAGE} AS keysync
RUN set -eux; \
    rm -f /etc/apt/apt.conf.d/50appstream /etc/apt/apt.conf.d/60icons; \
    retry() { n=0; until "$@"; do n=$((n+1)); [ "$n" -ge 3 ] && return 1; sleep 2; done; }; \
    retry apt-get -o APT::Update::Error-Mode=any update; \
    retry env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        gcc libc6-dev pkg-config libgtk-3-dev
COPY keysync/im-keysync.c /src/
RUN gcc -shared -fPIC -O2 -Wall -Werror -o /src/im-keysync.so /src/im-keysync.c \
        $(pkg-config --cflags --libs gtk+-3.0 x11)

FROM ${BASE_IMAGE}

LABEL org.opencontainers.image.title="GoldCage" \
      org.opencontainers.image.description="GoldCage 金丝笼 · Claude、Codex 和 Google AI 隔离桌面" \
      org.opencontainers.image.licenses="PolyForm-Noncommercial-1.0.0"

ARG CLAUDE_APT_FINGERPRINT=31DDDE24DDFAB679F42D7BD2BAA929FF1A7ECACE

# 底座默认走 Wayland。keysync 要向 X 服务器查询键码绑定，所以固定使用 X11 会话。
ENV TZ=America/Los_Angeles \
    LANG=en_US.UTF-8 \
    LC_ALL=en_US.UTF-8 \
    LANGUAGE=en_US:en \
    GTK_IM_MODULE=keysync \
    PIXELFLUX_WAYLAND=false

RUN set -eux; \
    # 不下载软件商店的图标和介绍。桌面用户无权用商店装软件，它们只会拖慢构建和 box-update。
    rm -f /etc/apt/apt.conf.d/50appstream /etc/apt/apt.conf.d/60icons; \
    printf 'Acquire::Retries "5";\nAcquire::http::Pipeline-Depth "0";\n' > /etc/apt/apt.conf.d/80retries; \
    retry() { n=0; until "$@"; do n=$((n+1)); [ "$n" -ge 3 ] && return 1; sleep 2; done; }; \
    retry apt-get -o APT::Update::Error-Mode=any update; \
    retry env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        tzdata locales \
        ca-certificates curl gnupg sudo openssh-client jq procps iproute2 util-linux \
        fonts-noto-cjk fonts-noto-color-emoji \
        fcitx5 fcitx5-chinese-addons fcitx5-frontend-gtk3 fcitx5-frontend-gtk4 \
        fcitx5-frontend-qt5 fcitx5-config-qt im-config \
        gnome-keyring libsecret-1-0 libsecret-tools dbus-x11 \
        konsole x11-utils x11-xserver-utils; \
    \
    # 镜像提供初始值。05-locale-proxy 启动时按实例的 TZ 重新设置。
    ln -snf "/usr/share/zoneinfo/$TZ" /etc/localtime; \
    echo "$TZ" > /etc/timezone; \
    sed -i 's/^# *en_US.UTF-8 UTF-8/en_US.UTF-8 UTF-8/' /etc/locale.gen; \
    locale-gen en_US.UTF-8; \
    update-locale LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 LANGUAGE=en_US:en

RUN set -eux; \
    retry() { n=0; until "$@"; do n=$((n+1)); [ "$n" -ge 3 ] && return 1; sleep 2; done; }; \
    # --- Claude 桌面版官方 apt 源（校验签名指纹）---
    retry curl -fsSLo /usr/share/keyrings/claude-desktop-archive-keyring.asc \
        https://downloads.claude.ai/claude-desktop/key.asc; \
    gpg --show-keys --with-colons /usr/share/keyrings/claude-desktop-archive-keyring.asc \
        | grep -q "fpr:::::::::${CLAUDE_APT_FINGERPRINT}:"; \
    echo "deb [arch=amd64,arm64 signed-by=/usr/share/keyrings/claude-desktop-archive-keyring.asc] https://downloads.claude.ai/claude-desktop/apt/stable stable main" \
        > /etc/apt/sources.list.d/claude-desktop.list; \
    \
    # --- Google Chrome 官方 apt 源 ---
    retry curl -fsSL https://dl.google.com/linux/linux_signing_key.pub \
        | gpg --dearmor -o /usr/share/keyrings/google-chrome.gpg; \
    echo "deb [arch=amd64,arm64 signed-by=/usr/share/keyrings/google-chrome.gpg] https://dl.google.com/linux/chrome/deb/ stable main" \
        > /etc/apt/sources.list.d/google-chrome.list; \
    \
    retry apt-get -o APT::Update::Error-Mode=any update; \
    # 容器桌面不需要 Cowork 的推荐依赖
    retry env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends claude-desktop; \
    retry env DEBIAN_FRONTEND=noninteractive apt-get install -y google-chrome-stable \
        || retry env DEBIAN_FRONTEND=noninteractive apt-get install -y chromium; \
    \
    # 固定、与真机无关的 machine-id
    echo "c1a0deb0c1a0deb0c1a0deb0c1a0deb0" > /etc/machine-id; \
    mkdir -p /var/lib/dbus; cp /etc/machine-id /var/lib/dbus/machine-id; \
    \
    # 软件源索引留给后面两步复用，最后一次 apt 安装后再删。
    apt-get clean

# OpenAI 的 Linux 图形客户端名为 chatgpt。首装用官方 stable 索引中的版本和摘要，
# 包自带签名软件源，后续 box-update 通过 APT 更新。
ARG CHATGPT_VERSION=26.1218.51550
RUN set -eux; \
    arch="$(dpkg --print-architecture)"; \
    case "$arch" in \
      amd64) digest=cb236399f84e7c71f5507bf3c5f1bebed5e1d23e69c941ffd336899a00444201 ;; \
      arm64) digest=b5eeb77a556ae83bc573e1a1c756df1e4a126e8d1e34ab9777688a5e2eebec26 ;; \
      *) echo "不支持的 ChatGPT 架构：$arch" >&2; exit 1 ;; \
    esac; \
    curl -qfsSL --proto '=https' --proto-redir '=https' --retry 3 --connect-timeout 20 \
        -o /tmp/chatgpt.deb "https://persistent.oaistatic.com/codex-app-prod/linux/deb/pool/main/c/chatgpt/chatgpt_${CHATGPT_VERSION}_${arch}.deb"; \
    echo "$digest  /tmp/chatgpt.deb" | sha256sum -c -; \
    apt-get -o APT::Update::Error-Mode=any update; \
    export DEBIAN_FRONTEND=noninteractive; \
    apt-get install -y --no-install-recommends /tmp/chatgpt.deb git nodejs; \
    if ! command -v npm >/dev/null; then apt-get install -y --no-install-recommends npm; fi; \
    test -x /usr/bin/chatgpt; test -s /usr/share/applications/chatgpt.desktop; \
    test -s /etc/apt/sources.list.d/chatgpt.sources; \
    apt-get clean; rm -f /tmp/chatgpt.deb

# Antigravity App 自带 APT 配置。首次安装用临时源，避免和包内的同名配置冲突。
RUN set -eux; \
    key=/usr/share/keyrings/antigravity-bootstrap.gpg; \
    source=/etc/apt/sources.list.d/antigravity-bootstrap.list; \
    curl -qfsSL --proto '=https' --proto-redir '=https' --retry 3 --connect-timeout 20 \
        https://us-central1-apt.pkg.dev/doc/repo-signing-key.gpg -o /tmp/antigravity-key.asc; \
    gpg --batch --dearmor -o "$key" /tmp/antigravity-key.asc; \
    echo "a22e1a7885381e4005b61884a5205892c39d15f5c262555e38b4fe5402ca8895  $key" | sha256sum -c -; \
    chmod 644 "$key"; \
    echo "deb [signed-by=$key] https://us-central1-apt.pkg.dev/projects/antigravity-auto-updater-dev/ antigravity-app-debian main" > "$source"; \
    apt-get -o APT::Update::Error-Mode=any update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends antigravity-app; \
    test -x /usr/bin/antigravity-app; test -s /usr/share/applications/antigravity-app.desktop; \
    test -s /etc/apt/sources.list.d/antigravity-app.list; test -s /etc/apt/keyrings/antigravity-repo-key.gpg; \
    rm -f "$source" "$key" /tmp/antigravity-key.asc; apt-get clean; rm -rf /var/lib/apt/lists/*

# CLI 装进镜像的系统路径，运行时的 /config 数据卷不会覆盖程序。
RUN --mount=type=cache,target=/root/.npm \
    HOME=/root npm install --global --prefix /usr/local --ignore-scripts --include=optional \
      --no-audit --no-fund @openai/codex@latest @google/gemini-cli@latest \
    && runuser -u abc -- env HOME=/tmp /usr/local/bin/codex --version \
    && runuser -u abc -- env HOME=/tmp /usr/local/bin/gemini --version

RUN --mount=type=bind,source=root/usr/local/bin/box-install-agy,target=/tmp/box-install-agy \
    bash /tmp/box-install-agy

# keysync 输入法模块：装进 GTK 3 模块目录并登记；ENV GTK_IM_MODULE=keysync 让所有 GTK 程序
# （Chrome、Claude 桌面版、终端）使用它。它不是中文输入法，也不起任何进程。
COPY --from=keysync /src/im-keysync.so /tmp/im-keysync.so
RUN set -eux; \
    dir="$(ls -d /usr/lib/*/gtk-3.0/3.0.0/immodules | head -n1)"; \
    install -m 644 /tmp/im-keysync.so "$dir/im-keysync.so"; rm -f /tmp/im-keysync.so; \
    "$(ls /usr/lib/*/libgtk-3-0*/gtk-query-immodules-3.0 | head -n1)" --update-cache; \
    grep -q '"keysync"' "$dir/../immodules.cache"

# 桌面会话入口：底座原来的 startwm.sh 改名保留，由本仓库的 startwm.sh 先清理环境变量再调用它
RUN test -f /defaults/startwm.sh && mv /defaults/startwm.sh /defaults/startwm.base.sh

# Webtop 的 Chromium 包装器会追加关闭沙箱的参数。
# 旧的系统菜单也会调用这个路径，统一让它直接启动系统 Chromium。
RUN set -eu; \
    if [ -f /usr/local/bin/wrapped-chromium ]; then \
        printf '%s\n' '#!/bin/sh' 'exec /usr/bin/chromium "$@"' > /usr/local/bin/wrapped-chromium; \
        chmod 755 /usr/local/bin/wrapped-chromium; \
    fi; \
    if id -nG abc | tr ' ' '\n' | grep -qx sudo; then gpasswd -d abc sudo; fi; \
    # 底座给 sudo 组放行了所有 polkit 操作（含 pkexec）。桌面用户不应由此取得 root。
    rm -f /etc/polkit-1/rules.d/49-lsio-sudo.rules

# Docker 用镜像内目录初始化新的命名卷。不要在启动时 chown 用户选择的宿主机路径。
RUN install -d -o 1000 -g 1000 -m 0750 /skills /workspace/Desktop /workspace/Downloads /workspace/code

COPY root/ /
# 旧 Windows 工作区可能仍是 CRLF。只处理本项目的脚本，避免改写底座提供的二进制文件。
RUN --mount=type=bind,source=root,target=/tmp/gc-root \
    set -eu; cd /tmp/gc-root; \
    for f in custom-cont-init.d/* usr/local/bin/* defaults/startwm.sh; do \
        sed -i 's/\r$//' "/$f"; chmod 755 "/$f"; \
    done

# 保留底座的网页客户端，在副本中固定像素密度，避免跨显示器时反复调整桌面分辨率。
RUN set -eux; \
    cp -a /usr/share/selkies/web /usr/share/selkies/web-fixed; \
    cp --remove-destination /usr/share/selkies/www/icon.png /usr/share/selkies/web-fixed/icon.png; \
    perl -0pi -e 'BEGIN { local $/; open my $f, "<", "/usr/local/share/dpr-snippet.html" or die; $s = <$f> } s#<head>#<head>$s#' \
        /usr/share/selkies/web-fixed/index.html; \
    grep -q '/\*dpr\*/' /usr/share/selkies/web-fixed/index.html

# 只给交互式终端提供硬件查询入口，保持系统工具和未配置桌面的行为不变。
RUN test -x /usr/bin/python3 && test -x /usr/bin/lscpu && test -x /usr/bin/lsblk && test -x /usr/sbin/dmidecode \
    && printf '\n. /usr/local/lib/goldcage/hardware.sh\n' >> /etc/bash.bashrc
LABEL goldcage.desktop.hardware="1"
