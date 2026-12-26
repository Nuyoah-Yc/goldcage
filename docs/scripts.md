# 用启动脚本部署

不想运行网页管理后台时，可以用启动脚本直接运行一台桌面。配置写在 `.env` 和 `proxy/sing-box.json` 里，桌面镜像与网页管理后台相同。

需要管理多台桌面、查看实时状态或多人使用时，请改用[网页管理后台](remote-desktop-admin.md)。用脚本创建的桌面以后可以在网页里接入，数据不变。接入后不要再运行启动脚本，否则两边会争用同一个端口。

[Linux](#linux-部署) · [macOS 与 Windows](#macos-与-windows-部署) · [局域网访问](#局域网访问) · [Clash 订阅](#内置-mihomo-和-clash-订阅可选) · [日常操作](#日常操作入口) · [多开](#一机多开多个账号) · [数据与备份](#数据与备份) · [升级](#从旧版升级)

## Linux 部署

支持 `amd64` 和 `arm64` 的 Linux 电脑或服务器，无需安装图形桌面。原生 Linux 容器与宿主机共享内核，详见[隔离边界](architecture.md#2-总体结构)。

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

### 方式一 · 使用现有代理

以下示例使用宿主机的 HTTP / SOCKS5 混合端口 7890。代理在其他机器时，将 `7890` 改为实际地址，例如 `192.168.1.9:7890`。

```bash
bash linux/goldcage.sh init --proxy 7890
bash linux/goldcage.sh start
```

脚本通过 [Docker 的 host-gateway](https://docs.docker.com/reference/cli/dockerd/#configure-host-gateway-ip) 让容器访问宿主机。只监听 `127.0.0.1` 的代理无法从容器访问。请让代理监听 Docker 网桥地址，并用防火墙仅允许所需容器网段访问，勿向公网开放代理端口。

如果 HTTP 和 SOCKS5 端口不同，请在 `init` 后、`start` 前分别核对 `.env` 的 `PROXY_URL`（HTTP）和 `proxy/sing-box.json` 的 `outbounds[0].server_port`（SOCKS5）。

### 方式二 · 使用内置 Mihomo

此模式默认直接联网构建，宿主机需能下载镜像和软件包。

```bash
bash linux/goldcage.sh init --mihomo
bash linux/goldcage.sh start
```

看到订阅管理地址后，在[订阅管理页](http://127.0.0.1:9091/) 使用 `admin` 和 `.env` 中的 `MIHOMO_SECRET` 登录，添加 HTTPS 订阅并验证。订阅生效前默认使用宿主机 SOCKS5 端口 `7897`（`HOST_PROXY_PORT`）。没有可用宿主机代理时，请勿勾选“通过宿主机代理下载订阅并连接节点”。订阅生效后可独立连接。详见[订阅管理](#内置-mihomo-和-clash-订阅可选)。

已有实例要从宿主机代理切换到内置 Mihomo 时，先保存工作并执行 `bash linux/goldcage.sh stop`，再在 `.env` 中设定 `COMPOSE_PROFILES=mihomo` 和 `SINGBOX_CONFIG=./proxy/sing-box.mihomo.json.example`。核对构建代理 `PROXY_URL` 后运行 `bash linux/goldcage.sh start`，脚本会补齐管理密钥。直接改动 sing-box 配置文件后，也要先停止再启动，让网关重新加载文件。

### 登录 Linux 桌面

脚本不会自动打开浏览器。看到桌面就绪提示后，在本机浏览器访问 [http://127.0.0.1:3000](http://127.0.0.1:3000)，默认用户名为 `desktop`，密码见 `.env` 的 `DESKTOP_PASSWORD`。首次直接运行 `start` 默认使用混合端口 7890，缩放倍率为 1。默认使用命名卷。如需共享目录，请预先创建专用目录，在 `.env` 中填写绝对路径，并确保容器用户 `1000:1000` 有读写权限。

**部署在远程服务器时**，保持服务器上的桌面端口只绑定回环地址。在自己的电脑上执行下面的命令，把 `user@host` 换成服务器的 SSH 用户和地址。保持隧道窗口打开，再访问上述本机地址。

```bash
ssh -N -L 127.0.0.1:3000:127.0.0.1:3000 user@host
```

使用内置 Mihomo 时，可在 `user@host` 前加 `-L 127.0.0.1:9091:127.0.0.1:9091 -L 127.0.0.1:9092:127.0.0.1:9092`。如果修改了桌面端口，隧道两端和本地浏览器都用同一端口，避免网页来源校验失败。部署完成后可直接查看[日常操作入口](#日常操作入口)。

## macOS 与 Windows 部署

### 1. 环境要求

- **macOS**（Apple Silicon / Intel）或 **Windows 10/11 64 位**（WSL 2）。主要在 macOS（Apple 芯片）上测试；Windows 脚本已在 Windows 11 + Docker Desktop 4.55（WSL 2）上实测。
- 建议宿主机内存 **16 GB+**，Docker Desktop 默认推荐分配 **10 核 CPU / 8 GB 内存**（容器 `MEM_LIMIT=6g` 留出 2 GB 余量防 OOM；按需动态占用），磁盘剩余 **15 GB+**
- 已安装 **Docker Desktop** 和本机代理软件（Clash / Mihomo / sing-box / Karing 等支持 SOCKS5 的客户端）
- 本机浏览器建议使用 **Chrome** 或 **Edge**

> **拉取镜像提示**：如果宿主机网络无法直连 `lscr.io` / `ghcr.io`，请在 **Docker Desktop → Settings → Resources → Proxies** 中填写本机代理地址后重启 Docker Desktop。

### 2. 配置代理（必做）

复制模板文件并填入你宿主机代理的端口。这个端口需要**同时支持 SOCKS5 和 HTTP**（即"混合端口"，Clash / Mihomo、Karing、v2rayN 等软件的默认端口就是）：运行时容器的外网流量经 SOCKS5 走代理，构建镜像时的下载经 HTTP 走代理。建议在代理软件中使用全局模式，避免国内域名被分流直连。如果你的软件把两种协议分在两个端口，下面第 1 步填 SOCKS5 端口，第 2 步填 HTTP 端口。原因和其他代理情况见 [技术架构](architecture.md) 的"代理协议"一节。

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

### 3. 构建并启动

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

## 局域网访问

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

## 内置 Mihomo 和 Clash 订阅（可选）

已部署的实例直接打开 [订阅管理](http://127.0.0.1:9091/)。用户名为 `admin`，密码是本机 `.env` 的 `MIHOMO_SECRET`。在“订阅地址”中粘贴自己的 HTTPS Clash 订阅链接，点击“验证并启用”。请勿把链接或管理密钥发到聊天、截图或问题报告中。

- **Windows 独立模式**由项目启动本地 Mihomo。无需运行 Clashmi，未添加有效订阅前桌面没有外网出口。连接节点时固定使用有默认网关的物理网卡，绕开宿主机代理软件的 TUN 模式，避免套两层代理。切换网络后会自动改用新网卡。重启电脑后运行 [windows/start.bat](../windows/start.bat)，停止用 [windows/stop.bat](../windows/stop.bat)。单独执行 Compose 命令不会启停 Windows 进程。
- **Docker 模式**在没有订阅时使用宿主机 SOCKS5 代理。新增订阅默认独立连接。也可以勾选“通过宿主机代理下载订阅并连接节点”，此时需保持宿主机代理运行。更改连接方式需重新提交链接并通过验证。
- 新订阅先由临时内核下载并测速。至少一个节点通过后才切换至 `AUTO`。验证失败保留原配置。Mihomo 每 12 小时通过 HTTPS 刷新订阅，只导入节点。订阅地址和节点缓存存放在 Windows 的 `.runtime/mihomo/data/` 或 Docker 的 `mihomo-data` 工作卷中，请勿共享或提交。
- [MetaCubeXD](http://127.0.0.1:9092/ui/) 可查看连接、流量和代理组。后端为 `http://127.0.0.1:9092`，密钥同 `MIHOMO_SECRET`。保持规则模式，选择 `GoldCage` 代理组。两个管理端口只监听本机。请在宿主机浏览器打开。
- 构建桌面时的联网方式由 `PROXY_URL` 指定。Docker Engine 或 Docker Desktop 拉取镜像时使用独立的代理设置。

<details>
<summary>安装 Windows 独立模式</summary>

1. 使用 Windows x64 和 Python 3.13 或以上版本，在项目根目录执行 `python -B mihomo/install_windows.py`。安装器校验内核、面板的 SHA-256，文件保存在本项目的 `.runtime/mihomo/`。
2. 在 `.env` 设置 `MIHOMO_WINDOWS=1` 和独立的 `MIHOMO_SECRET`，取消 `COMPOSE_PROFILES=mihomo`。从 Docker 版迁移时先停旧的 Mihomo 容器，保留工作卷。两个版本各自保存订阅。
3. 缺少代理配置时，Windows 启动脚本会自动生成。如已有配置，请备份并使用 [sing-box 模板](../proxy/sing-box.json.example)，将 SOCKS5 上游设为 `host.docker.internal`、端口 `17890`。网关已运行时执行 `docker compose kill -s HUP net` 热加载配置。
4. 运行 `windows/start.bat`，在订阅页添加链接。也可以用 `python -B mihomo/native.py start` 单独启动网关，使用 `status` 或 `stop` 检查或停止。只监听本机的 17890、9091 和 9092 端口，订阅验证时临时使用 19090。

</details>

<details>
<summary>给其他实例启用 Docker 版网关</summary>

在实例的 `.env` 设置 `COMPOSE_PROFILES=mihomo`、`HOST_PROXY_PORT`（宿主机 SOCKS5 端口）和独立的 `MIHOMO_SECRET`（建议 48 位随机十六进制字符）。多实例另设不重复的 `MIHOMO_PANEL_PORT`、`MIHOMO_DASHBOARD_PORT`。启动前确认宿主机代理已运行，并保留原有的桌面登录配置。

先执行 `docker compose up -d --build --wait mihomo` 并检查管理页，再备份原代理配置，将 [内置网关模板](../proxy/sing-box.mihomo.json.example) 复制到当前实例使用的 sing-box 配置路径。已运行的网关用 `docker compose kill -s HUP net` 热加载。多实例命令需附加对应的项目名和 env 文件。恢复时先还原备份并热加载网关，再停用 Mihomo。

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

## 数据与备份

- 两个容器都配置了自动重启。Docker 开机自启时，电脑重启后会恢复之前运行的桌面。
- 数据卷（名字见 `.env` 的 `DATA_VOLUME`，含所有登录态、Chrome 资料、Claude Code、SSH 密钥、身份文件）已在 `compose.yaml` 设为 `external: true`，即使误执行 `docker compose down -v` **也不会删除该卷**。旧版本安装没有设置 `DATA_VOLUME` 时，沿用原来的 `claudebox-home`。
- 备份：`mac/rebuild.command` 会先自动备份，其他系统可以手动备份。先停止桌面（运行中的浏览器数据可能只写了一半），再运行下面的命令，把 `desktop_config` 换成你的卷名。压缩包里有全部登录状态，只留给自己读取。
  ```bash
  docker run --rm -v desktop_config:/src:ro -v "$PWD":/bak alpine sh -c 'umask 077; tar czf /bak/desktop_config-backup.tar.gz -C /src .'
  ```
- 恢复时同样先停止桌面。下面的命令会清空数据卷现有的内容：
  ```bash
  docker run --rm -v desktop_config:/dst -v "$PWD":/bak:ro alpine sh -c 'tar tzf /bak/desktop_config-backup.tar.gz >/dev/null && find /dst -mindepth 1 -delete && tar xzf /bak/desktop_config-backup.tar.gz -C /dst'
  ```
- 每次重建镜像后，旧镜像会留在本机，每个约 13 GB。确认新桌面正常后，用 `docker image prune` 清理没有标签的旧镜像。

## 网络、内存与时区

- **网络边界**。代理配置没有直连兜底。网关启动前检查 TUN 设备，无法据此保证宿主机代理的分流规则、排除网段或网关异常退出时的网络行为。
- **切换网络时会短暂断网**：插拔网线、换 Wi‑Fi 时，部分代理软件（例如 Karing）会重启代理核心，容器会因此断网一两分钟，正在进行的 Claude 请求需要重发。网关已开启 DNS 乐观缓存，能让代理恢复后立即连通。修改 `proxy/sing-box.json` 后，用 `docker kill -s HUP goldcage-net-1` 热加载，不要重启 `net` 容器（会把桌面一起断网）。详见 [技术架构](architecture.md)。
- **Skill 共享**。显式配置 `SKILLS_DIR` 后，容器可写入对应宿主机目录。只共享专用副本，按需在容器中手动链接经审核的技能。
- **内存分配说明**：
  - Docker Desktop 与容器 `MEM_LIMIT` 均为**按需动态分配**（启动时仅占几十 MB～1-2 GB，不会直接吃满）。建议 Docker Desktop 虚拟机内存设 **8 GB**、`.env` 里 `MEM_LIMIT=6g`（留 2 GB 余量防虚拟机 OOM）；彻底退出 Docker Desktop 后内存会 100% 归还宿主机。
- **时区与地区**。在实例的 `.env` 中指定 IANA 时区，例如 `BOX_TZ=America/New_York`。保存工作后执行 `docker compose up -d --no-deps desktop` 重新创建桌面。已运行的容器仅重启不会重新读取环境变量。时区会自动适用夏令时规则，不会随代理切换自动改变。
- **登录保护**。桌面使用 Basic Auth，默认只允许回环地址的网页来源，关闭 Selkies 命令通道。请勿将桌面直接暴露到公网。

## 从旧版升级

请先备份数据，再运行 `bash linux/goldcage.sh rebuild`、`windows\rebuild.bat` 或 `mac/rebuild.command` 重建桌面镜像，让 Codex、Google Antigravity、Gemini 的新入口和登录设置生效。桌面底座已换成 Ubuntu 26.04 LTS + KDE Plasma，默认镜像名改为 `goldcage-desktop:3`。手动设置过 `DESKTOP_IMAGE` 时也要重建。登录状态和应用数据沿用原数据卷，XFCE 的面板和主题设置不会带到 KDE。升级后若容器无法上网，请核对 [TUN 地址](architecture.md#3-网络层)是否与 Docker 网络重叠。使用过旧版 hostrun 的用户请先[撤销旧密钥](usage.md#hostrun)，仅更新容器无法撤销宿主机的旧授权。
