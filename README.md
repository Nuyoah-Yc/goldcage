<p align="center">
  <img src="docs/assets/banner.jpg" alt="GoldCage · 晨光照亮雪峰，薄雾浮在深蓝色的湖面上" width="100%">
</p>

<h1 align="center">GoldCage · 金丝笼</h1>

<p align="center">
  <b>给 AI 编程工具一只金丝笼。</b>在 Docker 的隔离 Linux 桌面中使用 Claude、Codex、Google Antigravity 和 Gemini。<br>
  桌面通过浏览器登录，外网连接由 sing-box 网关转给宿主机代理或内置 Mihomo，支持多实例。
</p>

<p align="center">
  <a href="LICENSE"><img alt="许可：PolyForm Noncommercial 1.0.0" src="https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-b44b14?labelColor=0a1e46"></a>
  <img alt="宿主机：Linux / macOS / Windows" src="https://img.shields.io/badge/host-Linux%20%7C%20macOS%20%7C%20Windows-174b8e?labelColor=0a1e46">
  <img alt="架构：arm64 / amd64" src="https://img.shields.io/badge/arch-arm64%20%7C%20amd64-14688a?labelColor=0a1e46">
  <img alt="运行在 Docker Engine 或 Docker Desktop" src="https://img.shields.io/badge/runs%20on-Docker%20Engine%20%7C%20Desktop-174b8e?labelColor=0a1e46">
</p>

<p align="center">
  <a href="#快速部署">快速开始</a> ·
  <a href="#网页管理后台">网页管理后台</a> ·
  <a href="#linux-部署">Linux 部署</a> ·
  <a href="docs/architecture.md">技术架构</a> ·
  <a href="#一机多开多个账号">一机多开</a> ·
  <a href="docs/architecture.md#10-安全模型与已知限制">已知限制</a> ·
  <a href="docs/index.html">项目主页</a>
</p>

<table>
<tr>
<td width="33%" valign="top"><b>开箱即用</b><br>预装 Claude、ChatGPT（含 Codex）、Google Antigravity、Chrome 和命令行工具，首次启动时补装 Claude Code。</td>
<td width="33%" valign="top"><b>独立网关</b><br>sing-box 通过 TUN 转发外网流量和 DNS，未配置直连兜底。内网例外见架构说明。</td>
<td width="33%" valign="top"><b>环境统一</b><br>时区按实例配置，桌面和 Chrome 使用美式英文。每套实例单独保存应用配置。</td>
</tr>
<tr>
<td valign="top"><b>每台身份随机</b><br>主机名、硬件身份、machine-id 首次启动时随机生成，像真实的商用电脑，之后不再变化。</td>
<td valign="top"><b>一机多开</b><br>每套有独立的端口、数据卷和上游代理，可以各登录一个账号。</td>
<td valign="top"><b>宿主机任务</b><br>可选的 hostrun 只调用宿主机管理员预先授权的任务脚本。</td>
</tr>
</table>

> [!NOTE]
> 桌面默认只绑定本机并要求登录。请保护 `.env`、数据卷和共享目录，只在受信任的电脑上使用。运行不受信任的程序仍有风险，详见[已知限制](docs/architecture.md#10-安全模型与已知限制)。
>
> **从旧版升级**请先备份数据，再运行 `bash linux/goldcage.sh rebuild`、`windows\rebuild.bat` 或 `mac/rebuild.command` 重建桌面镜像，让 Codex、Google Antigravity、Gemini 的新入口和登录设置生效。桌面底座已换成 Ubuntu 26.04 LTS + KDE Plasma，默认镜像名改为 `goldcage-desktop:3`。手动设置过 `DESKTOP_IMAGE` 时也要重建。登录状态和应用数据沿用原数据卷，XFCE 的面板和主题设置不会带到 KDE。升级后若容器无法上网，请核对 [TUN 地址](docs/architecture.md#3-网络层)是否与 Docker 网络重叠。使用过旧版 hostrun 的用户请先[撤销旧密钥](#hostrun)，仅更新容器无法撤销宿主机的旧授权。

## 为什么选择 GoldCage（对比传统虚拟机）

传统方案通常把 Claude 塞进 Parallels / VMware / UTM 等完整虚拟机里，但存在三个老大难问题：**磁盘与内存占用极大、无法发挥宿主机真实硬件性能、且容易因手动装中文环境/代理配置疏漏暴露环境特征**。GoldCage 从架构上解决了这三点：

| 维度 | 传统虚拟机方案 | GoldCage（Docker 隔离大脑 + 宿主机身体） |
|---|---|---|
| **空间与内存占用** | 动辄占用 30–60 GB 磁盘，且常驻切走大块内存 | 多个实例可共用桌面镜像，CPU 和内存按需分配，数据卷 `external: true` 防误删 |
| **算力与硬件性能** | 计算在虚拟机中完成 | 通过 `hostrun` 调用事先授权的宿主机任务 |
| **网络与 DNS** | 由虚拟机配置决定 | sing-box TUN 和 DoH 代理外网流量，Compose 等待网关建立 tun0 后才启动桌面 |
| **环境纯净度** | 容易残留中文输入法、浏览器同步中文、错误时区 | 时区由 `BOX_TZ` 选择，语言为 `en_US.UTF-8`、无输入法进程、Chrome 策略锁纯英文并禁偏好同步、检测到 DMI 时使用覆盖层、每台独立随机的主机名、硬件身份和 `machine-id` |
| **开箱即用与维护** | 手工装桌面版、CLI、插件，升级繁琐 | 通过 `Update Apps` 统一更新桌面应用、四款命令行工具和浏览器 |

## 特性一览

- **桌面应用与命令行工具**
  - **[Codex (ChatGPT)](https://learn.chatgpt.com/docs/linux/linux-app)** 随官方 ChatGPT Linux 桌面预览版提供，支持 Ubuntu 26.04 LTS 的 `amd64` 和 `arm64`。部分功能可能受容器环境限制。
  - **[Codex CLI](https://learn.chatgpt.com/docs/codex/cli)** 独立预装，桌面快捷方式在 `/workspace/code` 中打开终端。
  - **[Google Antigravity App](https://antigravity.google/docs/getting-started/)** 和 **Antigravity CLI** 适用于个人 Google 账号。桌面图标可打开应用或在 `/workspace/code` 启动 `agy`。
  - **[Gemini CLI](https://geminicli.com/docs/get-started/authentication/)** 在终端运行 `gemini`，可使用 Gemini API 密钥或 Vertex AI。**Gemini (Web)** 用 Chrome 或 Chromium 独立窗口打开 [Gemini 网页版](https://gemini.google.com/app)。
  - **Claude Desktop**：官方 Linux 桌面端（支持 `arm64` / `amd64`）
  - **Claude Code CLI**：原生命令行版，预置 `Claude Code (Chrome)` 桌面快捷方式
  - **Claude Duet**：桌面独立 Web App 入口（`https://claude.ai/duet`）
  - **Google Chrome + 官方 Claude 插件**：通过 Chrome 托管策略（`ExtensionInstallForcelist`）自动预装官方 **Claude in Chrome** 插件（`fcoeoabgfenejglbffodgkkbkcdhcgfn`）并随 Chrome 自动保持最新
  - **一键升级**。在桌面或应用菜单打开 `Update Apps`，也可以在终端运行 `box-update`。更新程序检查 Claude、ChatGPT、Antigravity App、浏览器和四款命令行工具（Claude Code、Codex CLI、Antigravity CLI、Gemini CLI），并刷新 Chrome 插件策略。
- **透明代理与网关就绪检查**
  - 独立 `net` sidecar（`sing-box` TUN）接管全部出站流量与 DoH DNS，容器内无需暴露明文 `HTTP_PROXY` 环境变量
  - 强制锁死 `/etc/resolv.conf` 走 `tun0` 远端 DoH，防止裸 DNS 泄漏
  - 网关没有 `direct` 兜底出站。路由排除的本地网段、上游分流和网关故障属于独立情况，见[网络层说明](docs/architecture.md#3-网络层)。
  - 桌面无 `NET_ADMIN`、`SYS_ADMIN`、`SYS_TIME` 能力，普通用户只获准通过 sudo 运行指定的更新和自检命令。
- **环境与显示优化**
  - 使用实例的 `BOX_TZ` 时区，默认 `America/Los_Angeles`，桌面语言为 `en_US.UTF-8`
  - 每台安装首次启动时随机生成主机名、硬件身份（厂商、型号、序列号、UUID）和 `machine-id`：取值像真实的商用电脑，存在数据卷里不再变化，不同安装之间互不相同
  - 桌面会话启动前清掉容器配置用的环境变量，桌面里的程序看到的是普通桌面的环境
  - 针对 macOS Retina 屏与本机回环优化：原生 2x HiDPI 物理像素（`BOX_SCALE=2`，1080p 屏可改为 `1`）+ 浏览器原生光标 + 多线程 x264 4:4:4 编码 `60fps`（滚动帧间压缩更跟手）
- **一机多开**：同一台电脑可以同时运行多套，每套有独立的端口、数据卷（可以各登录一个账号）、主机名、硬件身份和上游代理，见下文"一机多开"

---

## 目录结构

```text
goldcage/
├─ compose.yaml                 容器编排（net 透明代理网关 + desktop 桌面）
├─ compose.dmi.yaml             DMI 硬件信息伪造覆盖层（按需自动启用）
├─ compose.admin.yaml           网页管理后台的编排（数据库、Redis、后端、前端）
├─ scaffold-system/             管理后台后端（Kotlin、Spring Boot），远程桌面模块在 scaffold-modules
├─ scaffold-vue/                管理后台前端（Vue 3），远程桌面页面在 src/modules/desktop
├─ LICENSE                      许可证：PolyForm Noncommercial 1.0.0（禁止商用）
├─ .env.example                 环境变量模板（复制为 .env 使用）
├─ proxy/
│  ├─ sing-box.json.example     sing-box 透明代理配置模板（复制为 sing-box.json）
│  └─ resolv.conf               只读 DNS 配置（配合 tun0 走远端 DoH）
├─ desktop/                     桌面镜像 Dockerfile 与初始化 / 工具脚本
│  └─ keysync/                  GTK 输入法模块源码（防中文丢字，构建镜像时编译）
├─ docs/
│  ├─ index.html                项目主页（可用 GitHub Pages 发布：Settings → Pages → main 分支的 /docs）
│  ├─ assets/                   雪峰日出图标、官网和 README 用的雪山湖景图
│  ├─ architecture.md           技术架构、隔离做法与已知限制
│  ├─ remote-desktop-admin.md   网页管理后台的使用、接口、权限与实现说明
│  └─ input-drop.md             中文输入丢字的原因、证据与修复
├─ tools/
│  └─ input-repro/              丢字复现与回归测试工具（在桌面容器里运行）
├─ linux/                       Linux 命令行脚本和 Docker Engine 网络配置
├─ mac/                         macOS 双击脚本（start / stop / update / check / config / rebuild / admin）
├─ windows/                     Windows 双击脚本与 .wslconfig 示例
├─ tests/                       离线检查，命令见「开发检查」
└─ .github/workflows/ci.yml     推送和合并请求时自动运行离线检查
```

---

## 快速部署

有两种用法，桌面镜像相同，可以同时使用：

| 用法 | 配置存在哪里 | 适合 |
|---|---|---|
| [网页管理后台](#网页管理后台) | 数据库，在网页里修改 | 管理多台桌面，查看实时状态，多人分权限使用 |
| 启动脚本（[Linux](#linux-部署)、[macOS 与 Windows](#macos-与-windows-部署)） | `.env` 和 `proxy/sing-box.json` | 只用一台桌面，或不想运行数据库 |

### 网页管理后台

在浏览器里新增、修改、启动、停止和删除桌面，实时查看状态、画面和资源占用。桌面的端口、密码、代理、内存等配置都存在数据库里，不需要 `.env`。每台桌面的文件都在自己的一个数据卷里，全部桌面共用一个镜像。

1. 安装并启动 Docker。首次使用先构建桌面镜像，约占 13 GB 磁盘：`docker build -t goldcage-desktop:3 desktop`。用启动脚本构建过的可以跳过。
2. 启动管理后台。Windows 双击 `windows\admin.bat`，macOS 双击 `mac/admin.command`，Linux 运行 `bash linux/admin.sh`。第一次会先构建，完成后显示 `admin` 的初始密码。
3. 打开 `http://127.0.0.1:5173`（其他设备用这台电脑的局域网 IP），用账号 `admin` 和上一步显示的初始密码登录，进入「远程桌面管理」。
4. 点「新增桌面」。如果电脑上已有用启动脚本创建的桌面，点「接入已有桌面」即可登记到数据库，桌面不会中断，登录状态和文件保持不变。
5. 升级镜像或清理数据之前，在桌面详情的「备份」里备份一次，需要时可以恢复到原来或新建的桌面。备份存在项目目录的 `backups` 文件夹，里面有登录状态，请妥善保管。

忘记 `admin` 的密码时，运行 `windows\admin.bat reset-password`、`mac/admin.command reset-password` 或 `bash linux/admin.sh reset-password`。

接入后请在网页里启动和停止这台桌面，不要再运行 `start` 脚本，否则两边会争用同一个端口。接口、权限、数据表和排查方法见[网页管理后台说明](docs/remote-desktop-admin.md)。

### Linux 部署

支持 `amd64` 和 `arm64` 的 Linux 电脑或服务器，无需安装图形桌面。原生 Linux 容器与宿主机共享内核，详见[隔离边界](docs/architecture.md#2-总体结构)。

- 安装本机 [Docker Engine](https://docs.docker.com/engine/install/)（建议 28 或更新版本）、Buildx 和 [Compose 插件](https://docs.docker.com/compose/install/linux/)（建议 v2.24 或更新版本，包括 v5）。
- 安装 Bash、curl 和 OpenSSL。建议预留至少 25 GB 磁盘空间，并按主机可用内存调整 `.env` 的 `MEM_LIMIT`。

在仓库根目录用部署账号检查环境。若某条命令失败，先确认该账号能访问本机 Docker，且系统或云服务商已提供 TUN 设备。

```bash
docker info >/dev/null
docker buildx version
docker compose version
test -c /dev/net/tun || echo "缺少 /dev/net/tun，请先启用 TUN"
```

**全新部署**请选择一种网络方式。已有配置请直接运行 `bash linux/goldcage.sh start`，脚本会保留已有设置并补齐缺项。

#### 方式一 · 使用现有代理

以下示例使用宿主机的 HTTP / SOCKS5 混合端口 7890。代理在其他机器时，将 `7890` 改为实际地址，例如 `192.168.1.9:7890`。

```bash
bash linux/goldcage.sh init --proxy 7890
bash linux/goldcage.sh start
```

脚本通过 [Docker 的 host-gateway](https://docs.docker.com/reference/cli/dockerd/#configure-host-gateway-ip) 让容器访问宿主机。只监听 `127.0.0.1` 的代理无法从容器访问。请让代理监听 Docker 网桥地址，并用防火墙仅允许所需容器网段访问，勿向公网开放代理端口。

如果 HTTP 和 SOCKS5 端口不同，请在 `init` 后、`start` 前分别核对 `.env` 的 `PROXY_URL`（HTTP）和 `proxy/sing-box.json` 的 `outbounds[0].server_port`（SOCKS5）。

#### 方式二 · 使用内置 Mihomo

此模式默认直接联网构建，宿主机需能下载镜像和软件包。

```bash
bash linux/goldcage.sh init --mihomo
bash linux/goldcage.sh start
```

看到订阅管理地址后，在[订阅管理页](http://127.0.0.1:9091/) 使用 `admin` 和 `.env` 中的 `MIHOMO_SECRET` 登录，添加 HTTPS 订阅并验证。订阅生效前默认使用宿主机 SOCKS5 端口 `7897`（`HOST_PROXY_PORT`）。没有可用宿主机代理时，请勿勾选“通过宿主机代理下载订阅并连接节点”。订阅生效后可独立连接。详见[订阅管理](#内置-mihomo-和-clash-订阅可选)。

已有实例要从宿主机代理切换到内置 Mihomo 时，先保存工作并执行 `bash linux/goldcage.sh stop`，再在 `.env` 中设定 `COMPOSE_PROFILES=mihomo` 和 `SINGBOX_CONFIG=./proxy/sing-box.mihomo.json.example`。核对构建代理 `PROXY_URL` 后运行 `bash linux/goldcage.sh start`，脚本会补齐管理密钥。直接改动 sing-box 配置文件后，也要先停止再启动，让网关重新加载文件。

#### 登录 Linux 桌面

脚本不会自动打开浏览器。看到桌面就绪提示后，在本机浏览器访问 [http://127.0.0.1:3000](http://127.0.0.1:3000)，默认用户名为 `desktop`，密码见 `.env` 的 `DESKTOP_PASSWORD`。首次直接运行 `start` 默认使用混合端口 7890，缩放倍率为 1。默认使用命名卷。如需共享目录，请预先创建专用目录，在 `.env` 中填写绝对路径，并确保容器用户 `1000:1000` 有读写权限。

**部署在远程服务器时**，保持服务器上的桌面端口只绑定回环地址。在自己的电脑上执行下面的命令，把 `user@host` 换成服务器的 SSH 用户和地址。保持隧道窗口打开，再访问上述本机地址。

```bash
ssh -N -L 127.0.0.1:3000:127.0.0.1:3000 user@host
```

使用内置 Mihomo 时，可在 `user@host` 前加 `-L 127.0.0.1:9091:127.0.0.1:9091 -L 127.0.0.1:9092:127.0.0.1:9092`。如果修改了桌面端口，隧道两端和本地浏览器都用同一端口，避免网页来源校验失败。部署完成后可直接查看[日常操作入口](#日常操作入口)。

### macOS 与 Windows 部署

#### 1. 环境要求

- **macOS**（Apple Silicon / Intel）或 **Windows 10/11 64 位**（WSL 2）。主要在 macOS（Apple 芯片）上测试；Windows 脚本已在 Windows 11 + Docker Desktop 4.55（WSL 2）上实测。
- 建议宿主机内存 **16 GB+**，Docker Desktop 默认推荐分配 **10 核 CPU / 8 GB 内存**（容器 `MEM_LIMIT=6g` 留出 2 GB 余量防 OOM；按需动态占用），磁盘剩余 **15 GB+**
- 已安装 **Docker Desktop** 和本机代理软件（Clash / Mihomo / sing-box / Karing 等支持 SOCKS5 的客户端）
- 本机浏览器建议使用 **Chrome** 或 **Edge**

> **拉取镜像提示**：如果宿主机网络无法直连 `lscr.io` / `ghcr.io`，请在 **Docker Desktop → Settings → Resources → Proxies** 中填写本机代理地址后重启 Docker Desktop。

#### 2. 配置代理（必做）

复制模板文件并填入你宿主机代理的端口。这个端口需要**同时支持 SOCKS5 和 HTTP**（即"混合端口"，Clash / Mihomo、Karing、v2rayN 等软件的默认端口就是）：运行时容器的外网流量经 SOCKS5 走代理，构建镜像时的下载经 HTTP 走代理。建议在代理软件中使用全局模式，避免国内域名被分流直连。如果你的软件把两种协议分在两个端口，下面第 1 步填 SOCKS5 端口，第 2 步填 HTTP 端口。原因和其他代理情况见 [docs/architecture.md](docs/architecture.md) 的"代理协议"一节。

```bash
cp .env.example .env
cp proxy/sing-box.json.example proxy/sing-box.json
```

1. 编辑 `proxy/sing-box.json`，将 `outbounds[0].server_port` 改为你的宿主机 SOCKS5 代理端口（例如 `7890`）：
   ```json
   "outbounds": [
     {
       "type": "socks",
       "tag": "upstream-proxy",
       "server": "host.docker.internal",
       "server_port": 7890,
       "version": "5"
     }
   ]
   ```
2. 编辑 `.env` 中的 `PROXY_URL`，构建时用 HTTP 代理。可选的共享目录具有读写权限，请只开放独立的工作目录，勿挂载用户主目录、SSH 配置、任务脚本、密钥或包含 `.env` 的仓库。以下是可选目录示例。
   ```env
   PROXY_URL=http://host.docker.internal:7890
   # 可选：自定义宿主机目录映射（容器内统一挂载在 /skills 与 /workspace/*）
   SKILLS_DIR=/Users/Shared/GoldCage/skills
   DESKTOP_DIR=/Users/Shared/GoldCage/Desktop
   DOWNLOADS_DIR=/Users/Shared/GoldCage/Downloads
   CODE_DIR=/Users/Shared/GoldCage/code
   ```

> **macOS 快捷方式**：首次双击 `mac/start.command`，若配置不存在，脚本会询问代理和数据目录。宿主机共享目录需在 `.env` 中显式配置。
> 若 macOS 15+ 提示无法打开下载的脚本，可在项目目录执行一次：`xattr -dr com.apple.quarantine .`
>
> **Windows 快捷方式**：首次双击 `windows\start.bat` 时，脚本同样会从模板生成配置、询问代理（填法同上）并当场测试，再询问数据目录，并按 Windows 的显示缩放设置 `BOX_SCALE`：200% 及以上用 2，其余用 1。启动完成后，用 Chrome（没有时用 Edge）的独立应用窗口打开桌面并最大化。代理软件请用全局模式：规则模式下国内网站会直连，暴露真实 IP，双击 `windows\check.bat` 可以看到两个出口是否一致。
>
> **桌面图标**：第一次启动成功后，脚本会在桌面放一个「GoldCage 金丝笼」图标（Mac 上是一个小程序，Windows 上是浏览器快捷方式）。双击它直接用 Chrome（Windows 上没有 Chrome 时用 Edge）的独立窗口打开 `http://127.0.0.1:3000`，不经过脚本。容器常驻后台，所以请把 Docker Desktop 设成开机自启（Settings → General → Start Docker Desktop when you sign in）。端口或项目位置变了，下次启动会自动更新图标。删除图标后，脚本不会重新创建。

#### 3. 构建并启动

双击启动脚本会补齐 `BOX_HOSTNAME` 和本机桌面密码。默认用户名为 `desktop`，自动生成的 48 位随机口令保存在对应实例的 `.env` 中，首次生成时在交互终端显示。它与 Claude、ChatGPT 和 Google 的账号密码分开使用，勿分享配置文件、终端截图或完整的 `docker compose config` 输出。

手动部署时请先填写 `BOX_HOSTNAME` 和 `DESKTOP_PASSWORD`。建议用密码管理器生成至少 24 位的随机口令。启动脚本接受至少 16 位英文字母、数字及 `. _ ~ -`，可用 `DESKTOP_USER` 修改桌面用户名。缺少密码时 Compose 会拒绝启动。

```bash
docker volume create desktop_config   # 数据卷，名字与 .env 的 DATA_VOLUME 一致；仅首次需要
docker compose build
docker compose up -d
```

硬件身份和 machine-id 在容器首次启动时自动生成，不用手动设置。

> 启动脚本会保留用户的 `compose.override.yaml`，按需追加 `-f compose.dmi.yaml`。手动部署时可按顺序用 `-f compose.yaml`、已有的用户覆盖文件、所需的 `-f compose.dmi.yaml` 指定配置。

启动完成后，用 Chrome / Edge 打开：

```text
http://127.0.0.1:3000
```

### 局域网访问

本机可以继续用 HTTP 回环地址。若要监听所有 IPv4 网卡，在实例的 `.env` 中设置以下三项。显式留空来源列表时，Selkies 会校验浏览器请求是否同源。

```dotenv
DESKTOP_BIND=0.0.0.0
DESKTOP_HTTPS_PORT=3001
DESKTOP_ALLOWED_ORIGINS=
```

在现有的 `compose.override.yaml` 中合并以下端口配置，保留已有的 `desktop` 和 `secrets` 项。覆盖文件对所有实例生效，每一套的 `.env` 都要设置各自不同的 HTTPS 端口，包括之后新建的实例，否则那一套无法启动。关闭 HTTPS 时，也要删掉这段端口配置。

```yaml
services:
  net:
    ports:
      - "${DESKTOP_BIND:-127.0.0.1}:${DESKTOP_HTTPS_PORT:?请设置 HTTPS 端口}:3001"
```

运行 `docker compose up -d` 后，其他设备用 `https://宿主机的实际IP:3001` 打开。远程访问需要安全上下文。内置证书为自签名，登录前请核对证书指纹或配置受信任证书。所有接口都将同时开放 HTTP 和 HTTPS，避免通过网络在 HTTP 页面输入口令，并通过防火墙限定可信来源。

> `compose.yaml` 固定了默认项目名 `goldcage`。同一台电脑上不要在另一个目录再启动一份，否则会替换掉正在运行的那套容器。需要多套并存时，用 `mac/new-instance.command` 或下文"一机多开"的方式。

---

## 内置 Mihomo 和 Clash 订阅（可选）

已部署的实例直接打开 [订阅管理](http://127.0.0.1:9091/)。用户名为 `admin`，密码是本机 `.env` 的 `MIHOMO_SECRET`。在“订阅地址”中粘贴自己的 HTTPS Clash 订阅链接，点击“验证并启用”。请勿把链接或管理密钥发到聊天、截图或问题报告中。

- **Windows 独立模式**由项目启动本地 Mihomo。无需运行 Clashmi，未添加有效订阅前桌面没有外网出口。连接节点时固定使用有默认网关的物理网卡，绕开宿主机代理软件的 TUN 模式，避免套两层代理。切换网络后会自动改用新网卡。重启电脑后运行 [windows/start.bat](windows/start.bat)，停止用 [windows/stop.bat](windows/stop.bat)。单独执行 Compose 命令不会启停 Windows 进程。
- **Docker 模式**在没有订阅时使用宿主机 SOCKS5 代理。新增订阅默认独立连接。也可以勾选“通过宿主机代理下载订阅并连接节点”，此时需保持宿主机代理运行。更改连接方式需重新提交链接并通过验证。
- 新订阅先由临时内核下载并测速。至少一个节点通过后才切换至 `AUTO`。验证失败保留原配置。Mihomo 每 12 小时通过 HTTPS 刷新订阅，只导入节点。订阅地址和节点缓存存放在 Windows 的 `.runtime/mihomo/data/` 或 Docker 的 `mihomo-data` 工作卷中，请勿共享或提交。
- [MetaCubeXD](http://127.0.0.1:9092/ui/) 可查看连接、流量和代理组。后端为 `http://127.0.0.1:9092`，密钥同 `MIHOMO_SECRET`。保持规则模式，选择 `GoldCage` 代理组。两个管理端口只监听本机。请在宿主机浏览器打开。
- 构建桌面时的联网方式由 `PROXY_URL` 指定。Docker Engine 或 Docker Desktop 拉取镜像时使用独立的代理设置。

<details>
<summary>安装 Windows 独立模式</summary>

1. 使用 Windows x64 和 Python 3.13 或以上版本，在项目根目录执行 `python -B mihomo/install_windows.py`。安装器校验内核、面板的 SHA-256，文件保存在本项目的 `.runtime/mihomo/`。
2. 在 `.env` 设置 `MIHOMO_WINDOWS=1` 和独立的 `MIHOMO_SECRET`，取消 `COMPOSE_PROFILES=mihomo`。从 Docker 版迁移时先停旧的 Mihomo 容器，保留工作卷。两个版本各自保存订阅。
3. 缺少代理配置时，Windows 启动脚本会自动生成。如已有配置，请备份并使用 [sing-box 模板](proxy/sing-box.json.example)，将 SOCKS5 上游设为 `host.docker.internal`、端口 `17890`。网关已运行时执行 `docker compose kill -s HUP net` 热加载配置。
4. 运行 `windows/start.bat`，在订阅页添加链接。也可以用 `python -B mihomo/native.py start` 单独启动网关，使用 `status` 或 `stop` 检查或停止。只监听本机的 17890、9091 和 9092 端口，订阅验证时临时使用 19090。

</details>

<details>
<summary>给其他实例启用 Docker 版网关</summary>

在实例的 `.env` 设置 `COMPOSE_PROFILES=mihomo`、`HOST_PROXY_PORT`（宿主机 SOCKS5 端口）和独立的 `MIHOMO_SECRET`（建议 48 位随机十六进制字符）。多实例另设不重复的 `MIHOMO_PANEL_PORT`、`MIHOMO_DASHBOARD_PORT`。启动前确认宿主机代理已运行，并保留原有的桌面登录配置。

先执行 `docker compose up -d --build --wait mihomo` 并检查管理页，再备份原代理配置，将 [内置网关模板](proxy/sing-box.mihomo.json.example) 复制到当前实例使用的 sing-box 配置路径。已运行的网关用 `docker compose kill -s HUP net` 热加载。多实例命令需附加对应的项目名和 env 文件。恢复时先还原备份并热加载网关，再停用 Mihomo。

订阅回归测试在隔离环境运行，使用虚拟节点，不加载任何真实配置或链接。

```bash
docker run --rm --network none --cap-drop ALL --entrypoint python -i goldcage-mihomo:1 - < tests/mihomo-integration.py
```

</details>

## 日常操作入口

Linux 列为 `bash linux/goldcage.sh` 的子命令，例如 `bash linux/goldcage.sh status`。运行 `bash linux/goldcage.sh help` 可查看全部命令。Linux 脚本会自动加载网桥与 DMI 配置，请优先使用脚本。

| 操作 | 桌面内操作 | Linux | Mac 脚本 | Windows 脚本 | 手动 Compose |
|---|---|---|---|---|---|
| 启动桌面 | — | `start` | 双击 `mac/start.command`，之后也可以双击桌面图标 | 双击 `windows\start.bat`，之后也可以双击桌面图标 | `docker compose up -d` |
| 查看状态 | — | `status` | — | — | `docker compose ps` |
| 停止桌面 | — | `stop` | 双击 `mac/stop.command` | 双击 `windows\stop.bat` | `docker compose stop` |
| **新建一套（多开）** | — | 手动配置 | 双击 `mac/new-instance.command` | — | 见下文"一机多开" |
| **一键升级应用** | 双击桌面 **`Update Apps`** | `update` | 双击 `mac/update.command` | 双击 `windows\update.bat` | `docker compose exec -u root desktop box-update` |
| 隐私与网络出口自检 | 终端运行 `box-check` | `check` | 双击 `mac/check.command` | 双击 `windows\check.bat` | `docker compose exec -u root desktop box-check` |
| 修改共享 / 数据目录 | — | 编辑 `.env` 后运行 `start` | 双击 `mac/config.command` | 双击 `windows\config.bat` | 编辑 `.env` |
| 重建本地镜像，应用代码和依赖变更 | — | `rebuild`，先自行备份 | `mac/rebuild.command` 备份命名数据卷并在失败时尝试回滚镜像，`--check` 只检查。宿主机目录须另行备份 | `windows\rebuild.bat`，请先自行备份 | `docker compose build --pull` 后 `docker compose up -d` |

Mac 脚本也可以在终端里带实例名运行，例如 `mac/start.command work`、`mac/rebuild.command --check work`。命令行方式操作某一套时，加上项目名和它的 env 文件：`docker compose -p goldcage-work --env-file instances/work/.env <命令>`。

---

## 一机多开（多个账号）

同一台电脑可以同时运行多套 GoldCage。每套互相独立：
- **数据和登录**。每套使用不同的桌面口令及 `DATA_VOLUME`。`/skills` 和 `/workspace/*` 默认也按 Compose 项目分卷。Mac 新建实例不会复制默认实例的共享路径。主动映射到同一宿主机目录的实例仍可互相读写。
- **旧工作目录**。原有 `scratch-code`、`scratch-skills`、`scratch-desktop`、`scratch-downloads` 卷不会删除。新实例默认不再挂载它们。如需旧文件，请先备份并按实例筛选复制。不要对存有工作文件的项目执行 `down -v`，它会删除项目工作卷。
- **端口**：默认实例用 3000，新实例从 3100 起自动分配，浏览器里分别打开；
- **身份**：主机名、硬件身份、machine-id 各自随机生成；
- **上游代理**：每套有自己的 `sing-box.json`，可以指向宿主机上不同的 SOCKS5 端口。

**新建**：双击 `mac/new-instance.command`，输入名字（例如 `work`），再确认这套用哪个代理（本机端口或局域网的 `IP:端口`），它会生成 `instances/work/` 下的配置并启动。新实例沿用默认实例的缩放和内存设置，按需单独配置共享目录，编辑 `instances/work/.env`。

**内存**：每套空闲时约占 1–2 GB，打开 Claude、ChatGPT、Antigravity 和 Chrome 后会更多。每多开一套，建议在 Docker Desktop 里多分配 4–6 GB，并按需调低各套 `.env` 里的 `MEM_LIMIT`。

**删除一套**（会永久删除这套的登录状态等数据，先确认不再需要）：
```bash
docker compose -p goldcage-work --env-file instances/work/.env down -v
docker volume rm desktop-work_config
rm -r instances/work
```
`-v` 会一并删除这一套的 `/workspace` 工作卷。需要留下里面的文件时，先复制出来，再删除。不加 `-v` 时，这些文件会出现在以后新建的同名实例里。

Linux 和 Windows 脚本只管理默认实例。手动多开请使用独立的 Compose 项目名和配置文件。Linux 下还需使用 `-f compose.yaml -f linux/compose.linux.yaml`，并按需追加自定义覆盖文件和 `-f compose.dmi.yaml`。各账号均需遵守对应服务的使用条款。

---

## 首次使用

1. 打开 `http://127.0.0.1:3000`，输入该实例的桌面用户名与密码。镜像不包含应用登录凭据，请在隔离桌面内登录所需的服务。
2. 使用 Codex 时，双击 **Codex (ChatGPT)**，登录 ChatGPT 后选择 **Codex**。命令行用户可双击 **Codex CLI**，或在项目目录运行 `codex`，按提示登录。
3. 使用个人 Google 账号编程时，打开 **Antigravity App** 或运行 `agy`。使用 API 密钥或 Vertex AI 时，可运行 `gemini` 并按提示配置。请勿将密钥写入项目源码或镜像。参见 [Google 的账号迁移说明](https://developers.google.com/gemini-code-assist/docs/deprecations/code-assist-individuals)。只需网页对话时，双击 **Gemini (Web)**。
4. 需要使用 Claude 时，分别登录 **Claude Desktop**、**Claude Code** 或 **Claude Duet**。打开 **Google Chrome** 后，托管策略会自动安装 **Claude in Chrome** 插件。
5. 运行一次自检（`box-check`），确认国内外出口 IP、DNS、时区与语言均符合预期。

---

<a id="hostrun"></a>
## 可选的宿主机任务（hostrun）

默认关闭。新版只允许执行宿主机指定的任务。任务脚本中固定可执行程序、参数、输入和工作目录。不要在宿主机上执行容器可以改写的代码、构建文件或配置。不要把宿主机的 `~/.ssh` 或任务目录共享给容器。

**旧版迁移**。先停止使用旧连接。在原宿主机账号下运行 `bash tools/hostrun/authorize.sh --revoke`，按提示粘贴旧公钥（通常来自容器 `/config/.ssh/id_host.pub`，自定义别名请用对应的 `.pub`）。工具会备份 `authorized_keys`，只撤销匹配的公钥。关闭已有 SSH 会话。检查旧版写入的 `~/.zshenv`、LaunchAgent、容器中的 SSH 别名及 Claude 全局说明，移除不再使用的配置。请勿粘贴私钥。

1. 在支持 OpenSSH 的宿主机上准备一个仅用于任务的普通账号。容器终端执行 `box-hostrun-setup --host-user 任务账号`，复制输出的公钥。
2. 在宿主机上用该账号进入一份可信、未共享的项目目录，执行 `bash tools/hostrun/authorize.sh`，按提示粘贴公钥。脚本安装受限制的强制命令，打印该密钥对应的任务目录。不要另行追加裸公钥。
3. 只将审核过的可执行脚本放入该目录。例如创建名为 `version` 的脚本，首行为 `#!/bin/sh`，第二行为 `exec /usr/bin/uname -s`，再赋予执行权限。任务名使用字母或数字开头，后续允许字母、数字、连字符、下划线，最多 48 位。
4. 在容器运行 `hostrun --check` 并在首次连接时核对宿主机指纹。用 `hostrun --ls` 查看任务，`hostrun version` 执行。后台任务需要宿主机安装 tmux，使用 `hostrun -d 作业名 任务名`，再用 `--log`、`--wait`、`--attach` 或 `--kill` 加作业名管理。每个作业使用新名字，日志保留在该密钥的 jobs 目录，由宿主机账号清理。

不再传递任意 Shell 命令、自动安装宿主机软件或同步钥匙串、环境和技能。撤销新授权时使用同一工具的 `--revoke` 和 `id_goldcage_tasks.pub`。
## 安全与注意事项

- **网页管理后台能控制 Docker**。后端挂载了 `/var/run/docker.sock`，能登录后台并管理桌面的人等同于能控制这台电脑上的 Docker。网页默认监听 `0.0.0.0`，同一网络的设备都能打开登录页，请使用强密码，不要暴露到公网。只想本机访问时，设置环境变量 `ADMIN_BIND=127.0.0.1` 后重新启动。首次启动会为 `admin` 生成随机密码，登录后请自行修改。脚手架自带两个使用公开密码的演示账号，建议停用或改密码，见[说明](docs/remote-desktop-admin.md#启动与更新)。
- **网页新建的桌面默认与宿主机隔离**。桌面里的程序连不到这台电脑和局域网的其他服务，也就打不开管理后台。需要 hostrun 时，在编辑页打开「访问宿主机」。用启动脚本创建的桌面，以及接入后还没改过这一项的桌面，仍可以访问宿主机。
- **持久化运行与关键数据防误删**：
  - `net` 与 `desktop` 均已配置 `restart: unless-stopped`，配合 Docker Engine 或 Docker Desktop 开机自启，电脑重启后可自动恢复之前运行的容器。
  - 数据卷（名字见 `.env` 的 `DATA_VOLUME`，含所有登录态、Chrome 资料、Claude Code、SSH 密钥、身份文件）已在 `compose.yaml` 设为 `external: true`，即使误执行 `docker compose down -v` **也不会删除该卷**。旧版本安装没有设置 `DATA_VOLUME` 时，沿用原来的 `claudebox-home`。
  - 用网页管理后台时，直接在桌面详情的「备份」里操作。用启动脚本时，`mac/rebuild.command` 会先自动备份，其他系统可以手动备份：先停止桌面（运行中的浏览器数据可能只写了一半），再运行下面的命令，把 `desktop_config` 换成你的卷名。压缩包里有全部登录状态，只留给自己读取。
    ```bash
    docker run --rm -v desktop_config:/src:ro -v "$PWD":/bak alpine sh -c 'umask 077; tar czf /bak/desktop_config-backup.tar.gz -C /src .'
    ```
  - 恢复时同样先停止桌面。下面的命令会清空数据卷现有的内容：
    ```bash
    docker run --rm -v desktop_config:/dst -v "$PWD":/bak:ro alpine sh -c 'tar tzf /bak/desktop_config-backup.tar.gz >/dev/null && find /dst -mindepth 1 -delete && tar xzf /bak/desktop_config-backup.tar.gz -C /dst'
    ```
  - 每次重建镜像后，旧镜像会留在本机，每个约 13 GB。确认新桌面正常后，用 `docker image prune` 清理没有标签的旧镜像。
- **网络边界**。代理配置没有直连兜底。网关启动前检查 TUN 设备，无法据此保证宿主机代理的分流规则、排除网段或网关异常退出时的网络行为。
- **切换网络时会短暂断网**：插拔网线、换 Wi‑Fi 时，部分代理软件（例如 Karing）会重启代理核心，容器会因此断网一两分钟，正在进行的 Claude 请求需要重发。网关已开启 DNS 乐观缓存，能让代理恢复后立即连通。修改 `proxy/sing-box.json` 后，用 `docker kill -s HUP goldcage-net-1` 热加载，不要重启 `net` 容器（会把桌面一起断网）。详见 [docs/architecture.md](docs/architecture.md)。
- **Skill 共享**。显式配置 `SKILLS_DIR` 后，容器可写入对应宿主机目录。只共享专用副本，按需在容器中手动链接经审核的技能。
- **Claude Code「本地」模式入口**：
  - 需使用桌面左下角原生 **`Claude`** 图标（Claude Desktop）里的 Code 标签页，或 **`Claude Code (Chrome)`** 终端；在 Chrome 网页版打开 `claude.ai/code` 会提示「本地（仅限桌面应用）」。
- **Chrome 纯英文环境与开机免弹窗**：
  - 已通过托管策略锁死 `en-US`、`ForcedLanguages: ["en-US", "en"]` 并禁用 Google `preferences` 偏好同步（防止登录 Google 账号后同步回中文）；同时已启用 `--password-store=basic` 避免刚开机弹出 GNOME Keyring 解锁授权框。
- **中文输入防丢字（keysync 模块）**：
  - 原因：键盘布局里没有的字（所有汉字）由 Selkies 临时绑到一个空闲 X 键码上，约 26 ms 后再按下这个键码。Chrome / Claude 桌面版通过 GTK 输入法上下文把按键换成文字，查的是 GTK 自己缓存的键码表；这份缓存要等程序主线程空下来才刷新。主线程一忙（Claude 桌面版同时跑着几个 Claude Code 会话时很常见），按键就按旧表翻译：这个字会丢掉，或者变成该键码上一次绑过的字。所以丢字时有时无，越是 Claude 正在输出时越容易出现。
  - 修法：镜像里编译并启用了一个很小的 GTK 输入法模块 `keysync`（`desktop/keysync/im-keysync.c`，环境变量 `GTK_IM_MODULE=keysync`）。按键时它直接向 X 服务器查询这个键码**当前**绑定的字符再提交，不依赖过期的缓存；其他按键原样交给 GTK 默认处理。它不是中文输入法，也不起任何进程。
  - 还有一种丢字：主线程卡顿过一次之后，Chrome 可能把轮换中的某个键码一直认成 Meta 修饰键，绑在这个键码上的字每次都丢。Selkies 让一个字一直占着同一个键码，所以表现为"总是那几个字打不进去，'的'却没事"。keysync 把这类字推迟到键抬起之后再提交，避开 Chrome 丢字的那段时间。
  - 效果：测试台里，主线程反复卡顿和卡顿之后的空闲输入都是 0 丢字、0 错字。测试台用的是 Google Chrome，Claude 桌面版的实际效果要靠日常使用确认；仍遇到丢字时，重启 Claude 桌面版即可清掉被认错的键码。详见 [docs/input-drop.md](docs/input-drop.md)。
  - 桌面启动时仍会预占 `keycode 8 / 93 / 197 / 202`（`30-user-setup`）。实测预占与否对丢字没有明显影响，保留只是为了少改动。
  - 只对 GTK 3 程序生效（Chrome、Claude 桌面版等）。Konsole 等 Qt 程序自己跟踪键码变化，不需要它。密码框不经过输入法模块。
  - 排查经过、测试数据和回归测试方法见 [docs/input-drop.md](docs/input-drop.md)。
- **内存分配说明**：
  - Docker Desktop 与容器 `MEM_LIMIT` 均为**按需动态分配**（启动时仅占几十 MB～1-2 GB，不会直接吃满）。建议 Docker Desktop 虚拟机内存设 **8 GB**、`.env` 里 `MEM_LIMIT=6g`（留 2 GB 余量防虚拟机 OOM）；彻底退出 Docker Desktop 后内存会 100% 归还宿主机。
- **macOS `Cmd+W` 快捷键说明**：
  - macOS 原生菜单栏会优先拦截普通浏览器的 `Cmd+W`。建议把 `http://127.0.0.1:3000` 装成独立 App：Chrome 菜单 →「投射、保存和分享」→「将页面作为应用安装…」，在弹出的对话框里可以把名字改成 **`GoldCage`**。应用默认名字取自 `.env` 的 `UI_TITLE`（默认 `Desktop`：这个值在容器里也读得到，所以默认不用项目名；不在乎的话可以直接设成 `UI_TITLE=GoldCage`）。然后在 **系统设置 → 键盘 → 键盘快捷键 → App 快捷键** 中，单独给这个 App 把 `关闭窗口`（英文 `Close Window`）改绑为其他组合键（如 `⌃⌥⌘W`）；或在窗口模式下直接使用 **`Ctrl+W`**。
- **多块显示器**：浏览器窗口在 Retina 屏和普通屏之间拖动时，桌面的分辨率和界面大小保持不变。网页客户端把像素密度固定为 `BOX_SCALE`，普通屏上的画面是按 2 倍分辨率渲染后缩小显示，更清晰。
- **时区与地区**。在实例的 `.env` 中指定 IANA 时区，例如 `BOX_TZ=America/New_York`。保存工作后执行 `docker compose up -d --no-deps desktop` 重新创建桌面。已运行的容器仅重启不会重新读取环境变量。时区会自动适用夏令时规则，不会随代理切换自动改变。
- **麦克风和摄像头**。默认在网页侧边栏手动打开。在 `.env` 设置 `SELKIES_MICROPHONE_ON_START=demand` 和 `SELKIES_WEBCAM_ON_START=demand` 并重新创建桌面后，桌面里的程序使用设备时，本机浏览器才请求权限。授权后桌面里的程序就能录音录像，不用时请在浏览器的网站设置里收回。局域网访问需要 HTTPS，浏览器不允许普通 HTTP 地址使用这些设备。
- **容器限制**：
  - Claude Desktop 的 **Cowork**（需 KVM 嵌套虚拟化）在 Docker 容器内不可用，建议直接用桌面里的 **Claude Code** 替代。
  - Docker Desktop for Mac 无物理 GPU 直通，重度编译或视频硬件转码可通过 `hostrun` 交给物理宿主机执行。
  - 桌面使用 Basic Auth，默认只允许回环地址的网页来源，关闭 Selkies 命令通道。请勿将桌面直接暴露到公网。
  - Webtop 和 sing-box 已按多架构镜像摘要固定。`--pull` 只拉取指定内容。更新版本时请审核新摘要并同步修改 Dockerfile 或 Compose。ChatGPT 安装包按版本和 SHA256 固定。其他 apt 软件包和命令行工具的版本仍可能随时间更新。

---

## 开发检查

推送到 `main` 或提交合并请求时，GitHub Actions 会自动运行除集成验收以外的检查。也可以在仓库根目录手动运行：配置测试只执行 `docker compose config`。Linux、Windows 与 Mac 脚本测试会模拟 Docker 和网络响应，不会启动真实桌面。

| 检查范围 | 命令 |
|---|---|
| Compose 配置和实例隔离 | `python tests/compose.py -v` |
| Linux 部署脚本 | `bash linux/test-goldcage.sh` |
| 管理后台启动脚本（Linux、macOS） | `bash linux/test-admin.sh` |
| Windows 启动、登录和退出码 | `powershell -NoProfile -ExecutionPolicy Bypass -File windows/test-goldcage.ps1` |
| Mac 启动、登录和重建检查 | `bash mac/test-goldcage.sh` |
| 桌面初始化、更新错误和临时目录保护 | `bash tests/desktop-scripts.sh` |
| hostrun 授权和撤销，已安装 tmux 时也检查后台任务 | 以普通用户运行 `bash tests/hostrun.sh` |
| Windows 独立模式的网卡绑定 | 在 Windows 上运行 `python -B tests/mihomo-native.py` |
| Dockerfile 构建检查 | `docker build --check desktop` |
| 管理后台后端，需要 JDK 25 和 Docker | 在 `scaffold-system` 运行 `./mvnw verify` |
| 管理后台前端 | 在 `scaffold-vue` 运行 `npm ci`、`npm run test:unit` 和 `npm run build` |

集成验收时使用独立测试实例。先验证未登录请求返回 HTTP 401、正确密码可以进入 KDE 桌面。再打开 Chrome 的 `chrome://sandbox`，检查实际沙箱状态。最后验证 `box-check` 和 `box-update` 的输出及退出码。测试账号和生产数据应分开。

## 许可证

本项目自己的代码、脚本、配置和文档，按 **[PolyForm Noncommercial License 1.0.0](LICENSE)** 授权（SPDX：`PolyForm-Noncommercial-1.0.0`）。这是"源码公开、禁止商用"的许可证，不属于 OSI 定义的开源许可证。

**允许（免费）：**
- 个人使用：个人学习、研究、实验、测试、爱好项目、私人娱乐，前提是没有预期的商业用途；
- 非营利机构使用：慈善组织、教育机构、公共研究机构、公共安全或卫生机构、环保组织、政府机构；
- 在上述用途范围内复制、修改、二次分发，但必须附上许可证全文（或其网址），并保留 LICENSE 开头以 `Required Notice:` 开头的版权声明行。

**不允许：**
- 任何商业用途。例如：公司或个人用它开展业务、拿它做付费服务或付费产品、把它或修改版出售或打包出售。公司内部用于业务也算商业用途。

如需商用，请另行取得授权。具体条款以 [LICENSE](LICENSE) 原文为准。

### 项目图标与宣传图

项目图标、[桌面壁纸](desktop/root/usr/share/backgrounds/desktop/mountain-lake.png)和宣传图都以雪峰日出为主题。图片尺寸和用途见[素材说明](docs/assets/README.md)。

### 第三方软件

`scaffold-system` 和 `scaffold-vue` 基于一个 MIT 许可的后台管理脚手架开发，原许可证保留在各自目录的 `LICENSE` 中，这部分代码按 MIT 许可使用。

除此之外，本仓库只包含 GoldCage 自己的脚本、配置和文档，不包含任何第三方程序。构建镜像或首次启动时，会从各自的官方来源下载并安装下列软件。它们各自遵循自己的许可证或服务条款，不受本项目许可证约束，也不因本项目而获得额外授权：
- LinuxServer.io 的 `webtop` 底座镜像，以及其中的 Selkies、KDE Plasma、Ubuntu 软件包；
- `ghcr.io/sagernet/sing-box`；
- Claude 桌面版、Claude Code（Anthropic）和 Claude in Chrome 插件；
- ChatGPT Linux 桌面预览版（含 Codex）和 Codex CLI（OpenAI）；
- Antigravity App、Antigravity CLI、Gemini CLI 和 Google Chrome（arm64 上可能改装 Chromium）；
- GTK 等编译 keysync 模块时用到的系统库。

使用 Claude、ChatGPT、Codex、Antigravity、Gemini 和 Chrome 时，需要遵守 Anthropic、OpenAI 和 Google 各自的服务条款。
