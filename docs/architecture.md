# GoldCage 技术架构

这份文档说明 GoldCage 由哪些部分组成、每一层怎么隔离、数据和流量怎么走，以及目前已知的限制。用启动脚本的部署步骤见 [Linux 部署](scripts.md#linux-部署)或 [macOS 与 Windows 部署](scripts.md#macos-与-windows-部署)。

## 1. 设计目标

- **隔离开发环境。** Claude、ChatGPT（含 Codex）、Antigravity App、Chrome 和四款命令行工具都运行在 Docker 容器里的 Linux 桌面中，用户在本机浏览器里操作这个桌面。
- **环境统一、可预测。** 时区、语言、浏览器语言、网络出口在容器里固定下来，不随宿主机变化。
- **网络出口**。网关接管外网流量，代理出站没有直连兜底。本地网段例外及失效边界见第 3 节。
- **宿主机任务（可选）**。`hostrun` 仅能请求由宿主机预先授权的任务，详见第 9 节。

## 2. 总体结构

```
宿主机（Linux / macOS / Windows）
 ├─ 浏览器 ──► http://127.0.0.1:3000（Selkies 网页客户端，需登录）
 ├─ 代理软件：SOCKS5 端口（例如 7890）
 ├─ 远程登录 sshd（可选，用于 SSH 隧道或 hostrun）
 └─ 原生 Linux 上的 Docker Engine，或 Docker Desktop 的 Linux 虚拟机
     ├─ net 容器（ghcr.io/sagernet/sing-box）
     │    持有 NET_ADMIN 和 /dev/net/tun；整个网络命名空间归它
     │    对外只发布 127.0.0.1:3000
     └─ desktop 容器（goldcage-desktop，本仓库构建）
          network_mode: service:net（共用 net 的网络，自己没有网卡，也没有网络权限）
          Selkies → Xvfb :1 → KDE Plasma → Claude / ChatGPT（含 Codex）/ Antigravity App / Chrome
                                → Claude Code / Codex CLI / Antigravity CLI / Gemini CLI
          /config                          ← 数据卷（DATA_VOLUME，每套一个）
          /skills、/workspace/{Desktop,Downloads,code} ← 启动脚本：数据卷或宿主机目录（可选，可读写）
                                                 网页管理后台：链接到 /config 里的同名目录，只用一个数据卷
```

原生 Linux 上运行的 **Docker Engine 与宿主机共享内核**。容器可能读到内核版本、CPU 型号和部分系统信息。DMI 覆盖只作用于指定目录。限制容器权限，并只共享应用需要的专用目录。参见 [Docker 容器与虚拟机的区别](https://docs.docker.com/get-started/docker-concepts/the-basics/what-is-a-container/)。

### 组成部分

| 部分 | 来源 | 作用 |
|---|---|---|
| `ghcr.io/sagernet/sing-box` | 直接拉取 | `net` 容器：TUN 透明代理网关 |
| `lscr.io/linuxserver/webtop:ubuntu-kde` | 直接拉取 | 底座：Ubuntu 26.04 LTS + KDE Plasma + Selkies，只用来构建，不直接运行 |
| `goldcage-desktop` | `desktop/Dockerfile` 本地构建 | `desktop` 容器：在底座上加装 Claude 桌面版、ChatGPT、Antigravity App、Chrome、Codex CLI、Antigravity CLI、Gemini CLI、字体、脚本和 keysync |
| 数据卷（`DATA_VOLUME`，新安装默认 `desktop_config`） | `docker volume create` | 挂在 `/config`：登录状态、Chrome 资料、Claude Code、SSH 密钥、身份文件（`.machine-id`、`.identity`） |
| `proxy/sing-box.json` | 由 `.example` 复制 | 网关配置：上游代理端口、DNS、路由 |
| `.env` | 由 `.env.example` 复制 | 端口、内存上限、缩放倍率、共享目录、伪造机器信息 |

## 3. 网络层

启用 [内置订阅管理](scripts.md#内置-mihomo-和-clash-订阅可选) 后，桌面仍由 sing-box 接管。桌面外部域名继续经现有 DoH 出口。Mihomo 独立模式另用 IP 地址指定的 DoH 服务器解析订阅和节点域名，避免依赖尚未就绪的节点。

- Windows 模式由启动脚本运行本项目的 Mihomo 和管理页，sing-box 连接 `host.docker.internal:17890`。Windows 端仅监听回环地址。未配置订阅时，`GoldCage` 组只包含 `REJECT`。订阅验证后该组只包含 `AUTO` 和订阅节点。连接节点、下载订阅和解析节点域名都从物理网卡发出（配置里的 `interface-name`，由 `mihomo/native.py` 自动识别），否则宿主机代理软件的 TUN 会截住这些连接，再代理一次。节点域名同时向 223.5.5.5、1.1.1.1 和 8.8.8.8 的 DoH 查询，取最先返回的结果。找不到物理网卡时不绑定。此模式不探测 Clashmi 端口，不修改 Windows 或 Docker Desktop 的代理设置。管理密钥来自项目的 `.env`。
- Docker 模式下，SOCKS5 上游是 Compose 网络中的 `mihomo:7890`，服务名交给 Docker 内部 DNS 解析。没有订阅时使用 `HOST`，指向宿主机的 SOCKS5 代理。密钥由 Compose secret 提供，代理端口不发布到宿主机。

Mihomo 通过 HTTPS 获取订阅，下载路径独立于待加载的节点组。勾选“通过宿主机代理下载订阅并连接节点”后，订阅下载和刷新使用 `proxy: HOST`，节点连接使用 `override.dialer-proxy: HOST`。已保存的连接方式同时用于验证、运行和重启。未勾选或旧配置未指定时，Mihomo 直接下载和连接节点。

订阅验证通过后切至 `AUTO`，用户也可手选具体节点。Mihomo 按 12 小时间隔刷新订阅，节点健康检查间隔为 10 分钟。管理页和 MetaCubeXD 控制器分别使用 Basic 和 Bearer 认证。下文介绍直接使用宿主机代理的默认配置。

**流量路径**：desktop 里任何程序发出的连接 → `tun0`（sing-box，gVisor 协议栈，`auto_route` + `strict_route`）→ SOCKS5 → 宿主机 `host.docker.internal:<端口>` → 宿主机代理 → 互联网。

- **DNS**：`/etc/resolv.conf` 以只读方式挂载为 `1.1.1.1 / 8.8.8.8`。sing-box 劫持所有 DNS 查询，改用 1.1.1.1 的 DoH，并经代理发出；只查 IPv4。只有 `host.docker.internal` 用本地解析。
- **DNS 乐观缓存**（`dns.optimistic`，需要 sing-box 1.14 及以上）：缓存过期的记录先照常返回，同时在后台刷新，最多沿用 1 小时。宿主机代理短暂不可用时，常用域名照样能解析；代理一恢复，连接就能立刻建立，程序不会因为 DNS 失败（`EAI_AGAIN`）而放弃。
- **TUN 地址不能和 Docker 网络重叠**。模板使用 `10.213.0.1/30`，在 Docker 默认的自动分配范围之外。旧模板用的是 `172.19.0.1/30`，同时运行多个 Compose 项目时，Docker 可能把 `172.19.0.0/16` 分给本项目，表现为网页打不开、容器无法上网。遇到时把 `proxy/sing-box.json` 里的 `address` 改成新值，再执行 `docker compose up -d --force-recreate` 重建两个容器。
- **改了 `proxy/sing-box.json` 后**：执行 `docker kill -s HUP goldcage-net-1` 就能热加载。不要单独重启 `net` 容器，桌面容器共用它的网络，重启后桌面会断网。`docker compose restart net` 会连带重启桌面，`docker restart` 不会。
- **断流边界**。代理出站没有 `direct` 兜底。Compose 等待网关中出现 `/sys/class/net/tun0` 才启动桌面。这项检查不验证实际出口、DNS、上游连通性或网关崩溃后的路由状态。网关异常退出并被 Docker 拉起后，桌面仍连着失效的旧网络，需要重启桌面：网页管理后台会在约一分钟内自动处理，启动脚本在下次运行 `start` 时处理。
- **改不了路由**：desktop 容器没有 `NET_ADMIN`，用 sudo 也改不了路由、关不掉 TUN。程序里也没有 `HTTP_PROXY` 之类的明文代理变量。
- **WebRTC**：Chrome、Claude、ChatGPT 和 Antigravity App 的启动参数里带 `--force-webrtc-ip-handling-policy=disable_non_proxied_udp`。
- **直连例外**：`127.0.0.0/8`、`172.16.0.0/12`（Docker 内部网络）、`192.168.65.0/24`（Docker Desktop 的宿主机地址段）不进 TUN。访问宿主机代理和 SSH 要靠这条路，代价是宿主机上对这些地址监听的服务，容器都能访问。

### Linux 访问宿主机代理

`net` 在主配置中把 `host.docker.internal` 指向 `host-gateway`。[Linux 覆盖文件](../linux/compose.linux.yaml)还为 `desktop.build` 和 `mihomo` 增加这一映射。[Docker 默认使用网桥地址](https://docs.docker.com/reference/cli/dockerd/#configure-host-gateway-ip)访问宿主机。若代理只监听宿主机的 `127.0.0.1`，这些连接会失败。让代理监听 Docker 网桥地址，并限制允许访问的容器网段。

`init --proxy` 同时设置构建代理和运行时的 SOCKS5 出站。若两种端口不同，请在启动前分别核对 `PROXY_URL` 和 `outbounds[0].server_port`。`init --mihomo` 使用内置网关模板，新建配置的 `PROXY_URL` 为空，构建时直接联网。镜像拉取遵循 Docker 守护进程的代理配置。管理端口默认只绑定本机，远程服务器可以使用 [SSH 本地端口转发](https://man.openbsd.org/ssh.1#L)。

### 代理协议：运行时 SOCKS5，构建时 HTTP

| 阶段 | 协议 | 谁在用 | 配置 |
|---|---|---|---|
| 运行时（容器里所有程序上网） | SOCKS5 | sing-box 网关，经 tun0 接住全部流量后转给宿主机代理 | `proxy/sing-box.json` 的 `outbounds[0]` |
| 构建镜像时（下载桌面应用、命令行工具和 apt 包） | HTTP | 构建过程中的 apt、curl、npm，通过 `HTTP_PROXY` 等构建参数 | `.env` 的 `PROXY_URL` |

- **运行时为什么用 SOCKS5**：网关在网络层接管所有流量，交给上游的不只是网页，还有 git 的 SSH（22 端口）、WebSocket、各种 API。SOCKS5 是与内容无关的通用转发，任意端口的 TCP 都能转，协议本身也支持 UDP。HTTP 代理只能用 CONNECT 隧道转非网页流量，不支持 UDP，有的还只放行 443 端口。
- **运行时为什么不用 `HTTP_PROXY` 环境变量**：有的程序不读它，会绕过去直连；有的程序会把它暴露出去。在网络层强制接管不依赖程序配合，断流保护才可靠。
- **构建时为什么用 HTTP**：构建用的临时容器里没有 sing-box，通过环境变量指定 apt、curl 和 npm 使用的代理，这些工具对 `http://` 代理支持最普遍。
- **对代理软件的要求**：
  - 代理软件运行在本机，`server` 固定为 `host.docker.internal`。在容器里看，`127.0.0.1` 是容器自己，不是宿主机。
  - 默认用同一个端口既当 SOCKS5、又当 HTTP，所以需要"混合端口"。Clash / Mihomo、Karing、v2rayN 等软件的默认端口就是这种。
  - 如果你的软件把两种协议分在两个端口：`sing-box.json` 填 SOCKS5 端口，`PROXY_URL` 填 HTTP 端口。
  - 不支持带账号密码的上游，需要的话手动在 `outbounds[0]` 里加 `username` / `password`。
  - 代理在局域网另一台机器上时，把 `server` 和 `PROXY_URL` 改成那台机器的地址，那台机器的代理要允许局域网连接。Linux 全新部署可运行 `bash linux/goldcage.sh init --proxy IP:端口`。Mac 和 Windows 首次启动时可填 `IP:端口`。已实测：Windows 11 用局域网里 Mac 上的 Karing。
- **UDP**：能不能经 SOCKS5 转出去，取决于代理软件对 SOCKS5 UDP 的支持。在维护者的环境里（macOS + Karing）实测 UDP 转不出去。影响很小：
  - Claude、Chrome、git 都走 TCP；
  - DNS 走 DoH（TCP），不受影响；
  - 网页的 QUIC（HTTP/3）会自动退回 TCP；
  - 只有网页语音、视频通话这类必须走 UDP 的功能用不了。
  
  断流保护仍然有效，UDP 不会绕开代理泄露出去。

## 4. 环境与身份层

| 项目 | 做法 | 位置 |
|---|---|---|
| 时区 / 语言 | Compose 将实例的 `BOX_TZ` 映射为 `TZ`，缺省为 `America/Los_Angeles`。启动时验证时区文件并同步 `/etc/localtime`、`/etc/timezone`、登录 shell 和 `/etc/environment`。语言为 `en_US.UTF-8` | `compose.yaml`、`Dockerfile`、`05-locale-proxy` |
| machine-id | 每台安装首次启动随机生成，存为 `/config/.machine-id`，每次启动复制到 `/etc/machine-id` | `10-identity` |
| 主机名 | 启动脚本首次运行时随机生成（常见英文名加常见后缀，例如 `maya-desktop`），写进 env 文件的 `BOX_HOSTNAME`，之后不再变。容器没有改主机名的权限，所以必须在宿主机上、容器创建前定下来 | `mac/lib-instance.sh`、`compose.yaml` |
| 硬件身份 | 容器首次启动时，从常见商用机型（Dell OptiPlex、联想 ThinkCentre、惠普 EliteDesk / ProDesk、华硕 PN 等）里随机选一款，按该厂商真实的格式生成序列号，UUID 随机，存进 `/config/.identity`（仅 root 可读），之后每次启动沿用 | `10-identity` |
| DMI 覆盖 | 启动脚本在容器内检测到 DMI 目录后启用 `compose.dmi.yaml`，用 tmpfs 盖住 `/sys/devices/virtual/dmi/id`，写入上面那套硬件身份。Docker Desktop for Mac 的虚拟机没有 DMI，这一层不起作用 | `compose.dmi.yaml`、`10-identity` |
| [按标识读取硬件配置](remote-desktop-admin.md#硬件配置) | 后台按 `desktop_instance.hardware_key` 读取对应的 `desktop.hardware.<标识>` 参数，校验后写入桌面容器的 `/etc/goldcage/hardware.json`。程序通过 `GOLDCAGE_HARDWARE_FILE` 读取 JSON，通过 `GOLDCAGE_HARDWARE_ROOT` 定位启动时生成的硬件快照，有 DMI 覆盖层时同步主板字段。原来的身份文件保持不变 | `DesktopSpecs.kt`、`10-identity`、`hardware.py`、`box-hardware` |
| 会话环境变量 | 桌面会话启动前，清掉容器配置、Selkies 画面参数和底座内部变量（`SELKIES_*`、`TITLE`、`LSIO_*`、`S6_*` 等），并从 PATH 去掉底座内部目录。身份信息和宿主机路径根本不再通过环境变量传进容器 | `desktop/root/defaults/startwm.sh` |
| 卷名与占位目录 | 卷名会出现在 `/proc/self/mountinfo` 里，新安装用通用名字；未设置的共享目录挂空的命名卷（`scratch-*`），不挂宿主机路径 | `compose.yaml` |
| 网页标题 | `UI_TITLE`（默认 `Desktop`），也是 Chrome"安装为应用"时的默认名字。它也会出现在 Selkies 进程的环境里，所以默认不用项目名；安装时可以在 Chrome 的对话框里改名 | `compose.yaml` |
| 硬件可见性 | 原生 Linux 上可见部分宿主机信息。macOS 和 Windows 使用 Docker Desktop 的 Linux 虚拟机，部分硬件信息由虚拟机提供 | 宿主机内核与 Docker 运行环境 |
| Chrome 语言与同步 | 托管策略：`ApplicationLocaleValue=en-US`、`ForcedLanguages`、`SpellcheckLanguage`，禁止同步 `preferences` | `desktop/root/etc/opt/chrome/policies/managed/` |
| WebGL | 容器没有显卡，Chrome 会屏蔽 Mesa 的软件渲染（llvmpipe），也不再自动回退。托管策略 `EnableUnsafeSwiftShader` 和 Electron 启动器的 `--enable-unsafe-swiftshader` 允许使用 SwiftShader，网页读到的渲染器是 SwiftShader，不是宿主机显卡。WebGPU 默认不可用：开关 `--enable-unsafe-webgpu` 能让它使用 SwiftShader，但 Chrome 每次启动都会显示安全警告条 | `desktop/root/etc/`、`box-launchers` |
| 麦克风和摄像头 | Selkies 转发本机浏览器的设备。默认在侧边栏手动打开，`.env` 设为 `demand` 时桌面一直有虚拟设备，程序使用时才请求权限 | `compose.yaml` |
| Chrome 首选语言 | 每次启动把 `Preferences` 里的 `accept_languages` 改回 `en-US,en`，并清掉同步带进来的中文项 | `30-user-setup` |
| 输入法 | 容器里不运行任何输入法进程（fcitx5 已安装，但默认不启动）。中文由宿主机的输入法组字，经 Selkies 送进来 | `30-user-setup`、第 7 节 |

**为什么这样随机。** 代码一开源，所有人都知道默认值和生成规则。所以要求是三条：
- **每台都不一样**：不能所有安装共用一套固定值，那样等于给所有用户打了同一个标签；
- **每个值都像真的**：不用 `box-3f9a` 这类一眼可识别的格式，取值范围要足够大，不能窄到让范围本身成为特征；
- **同一台永远不变**：每次启动都换反而可疑，还会被当成新设备。

旧安装的 env 文件里如果写的是明确的值，保持不变；如果还是旧版本的固定默认值（例如主机名 `debian-desktop`），下次启动时会换成随机生成的值。

`box-check`（在容器里以 root 运行）会把以上各项逐一查一遍：DMI、网卡与 MAC、硬件设备、挂载路径里有没有真实用户名、权限、时间与地区、网络与代理连通。第 8 部分"身份与特征"会检查主机名、硬件身份、卷名、网页标题、会话环境变量，以及有没有带项目名的文件，发现开源后人人都知道的默认值时直接报警。

## 5. 权限层

- desktop 不是特权容器，没有挂载 `docker.sock`，也没有直通任何设备。
- `abc` 的免密 sudo 限于无参数的 `box-check`、`box-update` 和 `box-update --quiet`。初始化时检查 sudoers 语法和实际授权。宿主机上具有 Docker 权限的用户仍然能管理容器。
- `security/chromium-seccomp.json` 基于 [Moby seccomp v0.3.0](https://github.com/moby/profiles/tree/seccomp/v0.3.0/seccomp)，按 [Playwright 的容器说明](https://playwright.dev/docs/docker)增加了 `clone`、`setns`、`unshare`。这些规则适用于整个桌面容器，未授予 `SYS_ADMIN` 或 `NET_ADMIN`。上游许可证见 [LICENSE.moby-profiles](../security/LICENSE.moby-profiles)。
- 内存上限由 `MEM_LIMIT` 控制（根据 Linux 主机或 Docker Desktop 虚拟机的可用内存设置），`/dev/shm` 为 2 GB。

## 6. 桌面与串流层（Selkies）

- 底座镜像用 [Selkies](https://github.com/selkies-project) 把桌面串流到浏览器：`Xvfb :1` 上运行 KDE Plasma，Selkies 抓取画面，用 x264 编码（4:4:4、60 帧、多线程），通过 WebSocket 推给浏览器；键盘鼠标事件反方向送回，用 XTEST 注入 X。
- 画面参数都在 `compose.yaml` 里，以 `SELKIES_*` 开头。`BOX_SCALE=2` 时，桌面按 2 倍 HiDPI 渲染，适合 Retina 屏。
- **固定像素密度**：Selkies 的网页客户端默认用"浏览器窗口尺寸 × 显示器像素密度"作为远程分辨率。浏览器在 Retina 屏（密度 2）和普通屏（密度 1）之间拖动时，分辨率会在 3024×1820 和 1512×910 之间来回跳；桌面程序的缩放倍率是固定的，所以界面会忽大忽小，分辨率变大后旧窗口也不会跟着变，多出来的区域是黑的。现在的做法是：
  - 容器启动时，`40-desktop` 将 `SELKIES_WEB_ROOT` 指向 `web-fixed`。网页客户端将 `devicePixelRatio` 固定为桌面缩放倍率（`GDK_SCALE`，来自 `BOX_SCALE`）。
  - 结果是窗口无论放在哪块屏上，远程分辨率都一样，界面大小一致；普通屏上画面按 2 倍分辨率渲染再缩小显示。实测：像素密度 1 和 2 的浏览器请求的分辨率相同。
- **固定使用 X11 会话**：底座的 KDE 默认走 Wayland，Dockerfile 用 `PIXELFLUX_WAYLAND=false` 改回 X11。keysync 要向 X 服务器查询键码绑定，Wayland 下不起作用。
- KDE 的系统级默认设置在 `desktop/root/etc/xdg/`：关闭锁屏和切换用户（桌面用户没有登录口令，锁住后无法再进入）、KWallet、文件索引，并把默认浏览器设为 Chrome。用户自己的设置存在数据卷里。锁屏和切换用户之外的各项都可以在桌面里改回。
- Selkies 在容器里监听 3000（HTTP）和 3001（HTTPS）。默认仅发布本机 HTTP 端口。通过 `DESKTOP_BIND=0.0.0.0` 和 [HTTPS 映射](scripts.md#局域网访问) 可以对全部 IPv4 网卡提供访问。
- 访问地址：网页客户端解码画面要用浏览器的 WebCodecs，它只在"安全上下文"里可用。所以用 HTTP 访问时，只能用 `http://127.0.0.1:3000` 或 `http://localhost:3000`；换成局域网 IP 或其他主机名，页面会提示需要 HTTPS。
- 桌面登录使用 Webtop Basic Auth，用户名和口令来自 `DESKTOP_USER` 与 `DESKTOP_PASSWORD`。未设置 `DESKTOP_ALLOWED_ORIGINS` 时仅允许本机回环来源，显式设置为空时校验同源。命令通道关闭。桌面会话清理登录环境变量。掌握 Docker 管理权限的人仍可读取容器配置。

## 7. 输入链路与 keysync

1. 宿主机输入法组好字。Selkies 网页客户端先把拼音字母逐个发到桌面，再发退格删掉，最后发汉字。
2. 键盘布局里没有汉字。Selkies 从约 15 个空闲 X 键码里挑一个，临时绑成这个汉字，约 26 ms 后按下。
3. 应用通过 GTK 输入法上下文把按键翻译成文字。

应用主线程卡顿时，第 3 步会用到过期的键码表，造成错字或丢字。镜像内置的 GTK 输入法模块 **keysync**（`desktop/keysync/im-keysync.c`，`ENV GTK_IM_MODULE=keysync`）会在每次按键时向 X 服务器查询当前的绑定，从而消除错字。卡顿还会让 Chrome 把轮换中的某个键码一直认成 Meta 键，绑在它上面的字每次都丢；keysync 把这类字推迟到键抬起后再提交，测试台里不再丢字。详见 [input-drop.md](input-drop.md)，复现工具在 `tools/input-repro/`。

## 8. 应用层

| 应用 | 安装方式 | 说明 |
|---|---|---|
| [ChatGPT（含 Codex）](https://learn.chatgpt.com/docs/linux/linux-app) | 构建时按架构下载官方 Linux 预览版 `.deb`，固定版本并校验 SHA256 | 支持 Ubuntu 26.04 LTS 的 `amd64` 和 `arm64`。在 `Codex (ChatGPT)` 中登录后选择 Codex，后续通过 apt 更新。 |
| [Codex CLI](https://learn.chatgpt.com/docs/codex/cli) | 构建时用 npm 全局安装 `@openai/codex@latest` | 命令位于 `/usr/local/bin/codex`。桌面入口在 `/workspace/code` 启动，也可直接在项目目录运行 `codex`。 |
| [Google Antigravity App](https://antigravity.google/docs/getting-started/) | 从 Google 签名 APT 源安装 `antigravity-app` | 预装桌面应用，支持 Ubuntu 的 `amd64` 和 `arm64`，可在应用内登录个人 Google 账号。 |
| Antigravity CLI | 构建时按架构下载官方发布包并按清单核对 SHA512 | 命令为 `/usr/local/bin/agy`，桌面快捷方式在 `/workspace/code` 启动。 |
| [Gemini CLI](https://geminicli.com/docs/get-started/authentication/) | 构建时用 npm 全局安装 `@google/gemini-cli@latest` | 命令为 `/usr/local/bin/gemini`，快捷方式在 `/workspace/code` 启动。支持 Gemini API 密钥或 Vertex AI。 |
| Gemini (Web) | Chrome 或 Chromium 使用 `--app=https://gemini.google.com/app` | 独立浏览器窗口，无需安装额外的 Gemini 客户端。 |
| Claude 桌面版 | 官方 apt 源，构建时校验签名指纹 | 使用 `--password-store=gnome-libsecret`。若 Compose 提供独立的 `desktop_keyring` secret，KDE 登录时用它解锁 GNOME 钥匙环，否则可能弹出首次设密提示。 |
| Claude Code | 首次启动时，用官方脚本以普通用户身份装进 `/config/.local` | 装在数据卷里，可以自己更新；桌面图标"Claude Code (Chrome)"会带 `--chrome` 启动 |
| Google Chrome | 官方 apt 源（arm64 没有官方包时退回 Chromium） | 托管策略强制安装 Claude in Chrome 插件；启动参数 `--password-store=basic` |
| Claude Duet | Chrome `--app` 方式打开 `https://claude.ai/duet` | 只是一个启动器 |

镜像不包含应用登录凭据。请在隔离桌面内分别登录所需的应用和 CLI，不要将 API 密钥写入项目或镜像。使用个人 Google 账号编程时请选用 Antigravity，详见 [Google 的迁移说明](https://developers.google.com/gemini-code-assist/docs/deprecations/code-assist-individuals)。ChatGPT Linux 桌面版处于预览阶段，部分功能在容器内可能不可用。

启动器由 `box-launchers` 以普通用户身份生成，位于 `/config/.local/share/applications` 和桌面。旧启动器中的 `--no-sandbox` 参数会被移除。浏览器沙箱需要 Linux 用户命名空间，无法使用时不自动降级。

启用钥匙环自动解锁的实例应妥善备份 `.env`、`compose.override.yaml` 和对应的用户数据卷。若 `desktop_keyring` 从 `DESKTOP_KEYRING_PASSWORD` 读取口令，请保留这个独立值。修改网页桌面登录密码时只修改 `DESKTOP_PASSWORD`。自动解锁意味着同一桌面用户的程序也可访问解锁后的凭据。

## 9. 宿主机通道（hostrun，可选）

默认关闭。容器通过 `box-hostrun-setup` 生成独立的 `id_goldcage_tasks` 密钥。宿主机任务账号在可信目录中运行 `tools/hostrun/authorize.sh`，由宿主机写入带 `restrict` 和强制命令的公钥条目。请参阅 [OpenSSH 授权选项](https://man.openbsd.org/sshd.8#AUTHORIZED_KEYS_FILE_FORMAT)。

每把密钥拥有单独的任务目录。`dispatch.sh` 校验完整请求，拒绝任意命令、路径和额外参数。可执行任务由宿主机维护，输入和工作目录在任务脚本内指定。后台作业使用独立的 tmux 服务。`--attach` 返回已结束作业的输出，`--log` 可查看运行中的日志。

旧版 SSH 授权和登录会话不受容器更新控制。撤销步骤见[宿主机任务](usage.md#hostrun)。

## 10. 安全模型与已知限制

GoldCage 限制桌面应用及其打开的网页通过常见途径读取宿主机的硬件、网络和地区特征。它**不是**防御恶意代码的沙箱。下面几处边界需要使用者心里有数：

1. **宿主机任务的权限取决于任务脚本**。使用专用非管理员账号，切勿把任务目录、SSH 目录或该账号的主目录共享给容器。构建脚本、插件、依赖和配置也可能执行代码，任务只能处理可信输入。
2. **本机网页桌面要求登录**。Basic Auth 不能代替传输加密。请保持回环绑定，保护 `.env` 和数据卷。不要公开 Compose 展开结果或含凭据的日志。
3. **应用沙箱**。默认启动器保持沙箱开启。可通过 Chrome 的 `chrome://sandbox` 检查实际状态。桌面内的其他进程仍可能读取同一用户的数据。
4. **中文输入丢字只在测试台里验证过。** keysync 在测试台（Google Chrome）里已经做到 0 丢字，Claude 桌面版（Electron）上的效果要靠日常使用确认，见第 7 节。
5. **宿主机切换网络时，容器会断网一两分钟。** 插拔网线、换 Wi‑Fi 时，一些代理软件（例如 Karing）会重启自己的代理核心；重启期间，它给容器用的 SOCKS 端口不可用。容器只能走代理（断流保护），所以这段时间完全断网，正在进行的 Claude 请求会失败，需要重发。DNS 乐观缓存能缩短恢复时间，但无法消除这段断网。如果代理软件有"网络变化时重启核心"之类的选项，关掉它最有效。
6. **镜像更新**。Webtop 和 sing-box 固定多架构摘要。维护者需定期核对上游版本、更新摘要并重新测试。ChatGPT 的安装包固定版本和分架构 SHA256 摘要，更新时应同步修改这两项。其他 apt 包和命令行工具的版本仍可能变化。
7. **应用升级。** 启动脚本不会自动升级镜像。双击 `Update Apps` 或运行 `update` 脚本可更新应用。ChatGPT、Claude 桌面版、Antigravity App、Codex CLI、Antigravity CLI、Gemini CLI 和浏览器的升级写入容器层，重建后会回到镜像内的版本。重建镜像时，没有变化的安装步骤直接使用构建缓存，不会取得应用的新版本，所以重建后请再运行一次更新。Claude Code 另装在数据卷内。
8. **Linux 和 Windows 脚本只管理默认实例**，多开请用命令行。macOS（Apple 芯片）是主要测试平台，Windows 脚本在 Windows 11 上实测过。
9. **有些特征去不掉。** 容器毕竟是 Docker 里的远程桌面：Docker Desktop 的 `linuxkit` 内核、linuxserver 底座的用户名 `abc` 和 `HOME=/config`、Xvfb 和 Selkies 进程、软件渲染的 WebGL、装着中文字体，这些都看得出来。它们说明的是"这是 Docker 里的远程桌面"，而不能单独指向 GoldCage。另外，项目开源后，镜像里的脚本名（`box-*`、`hostrun`）谁都知道，主动翻文件系统的程序总能认出来。去特征化的目标是：遥测常收集的标识（主机名、machine-id、硬件身份、环境变量、卷名）每台随机、不带项目名，而不是让容器和真机无法区分。
10. **旧安装的数据卷名还是 `claudebox-home`**，会出现在挂载信息里。想改名需要迁移数据：停止这套 → 新建一个通用名字的卷并把数据复制过去 → 在 env 文件里设置 `DATA_VOLUME` → 启动。`box-check` 会对此报警。

## 11. 启动与运维流程

**容器启动顺序**（linuxserver 的 s6 初始化）：
1. `05-locale-proxy`：应用实例时区和语言；
2. `10-identity`：生成或恢复 machine-id 和硬件身份（`/config/.identity`），有 DMI 时写入覆盖层；
3. `30-user-setup`：配置 sudo，首次安装 Claude Code（只在数据卷里还没有时），生成启动器、自启动项和 HiDPI 设置，修正 Chrome 语言；
4. Selkies 启动 `Xvfb :1` 和 KDE Plasma。在桌面里注销后，Selkies 会重新启动会话，`startwm.sh` 先清掉上一个会话留下的 Plasma 组件。自启动项负责解锁钥匙环、预占几个特殊键码，以及首次登录时设置壁纸（`box-wallpaper`）。

启动时 `box-update --ensure-cli` 仅补装或验证 Claude Code。桌面应用升级由用户触发。

**宿主机脚本**

[Linux 入口](../linux/goldcage.sh)使用 `bash linux/goldcage.sh <命令>` 管理默认实例。脚本从仓库根目录读取配置，不打开图形窗口。Mac 和 Windows 使用各自目录中的脚本。

| 脚本 | 作用 |
|---|---|
| `init`（Linux） | 首次生成网络配置、主机名和登录口令，无需启动容器。已有配置时，不带参数补齐缺项 |
| `status`（Linux） | 查看默认实例的容器状态，包括已停止的容器 |
| `start` | 初次生成配置和独立桌面口令，确认目标项目和镜像，必要时构建并按需加入 DMI 覆盖。网关和桌面启动后核对绑定、匿名登录挑战和容器内认证成功响应。超时返回失败 |
| `new-instance`（仅 Mac） | 在 `instances/<名称>/` 创建独立实例，不继承桌面密码或宿主机共享路径。 |
| `stop` | `docker compose stop`，保留数据。Mac 可选择一套或全部实例 |
| `update` | 在容器里运行 `box-update`，升级 Claude 桌面版、ChatGPT、Antigravity App、四款命令行工具和浏览器 |
| `check` | 在容器里运行 `box-check` |
| `config`（Mac 和 Windows） | 重新设置数据目录并重启。Linux 直接编辑 `.env`，再运行 `start` |
| `rebuild` | Mac 会备份命名数据卷、给旧镜像打实例专用标签并在自检失败时尝试恢复镜像。`--check` 只验证配置与存储。Windows 按固定摘要拉取网关和底座并重建。Linux 重新构建并启动。Windows 和 Linux 需先自行备份，Mac 的宿主机目录也需自行备份 |

Mac 脚本都可以在终端里带实例名运行，例如 `mac/start.command work`；`rebuild` 还接受 `--check`。

**数据持久化**：用户数据卷、工作卷和绑定的宿主机目录在容器重建后保留。只有 `/config` 命名卷声明为 external，`docker compose down -v` 会删除项目工作卷。

## 12. 一机多开

同一份 `compose.yaml` 可以起多套，每套是一个独立的 compose 项目：

| | 默认实例 | 其他实例（例如 `work`） |
|---|---|---|
| 配置 | 根目录 `.env`、`proxy/sing-box.json` | `instances/work/.env`、`instances/work/sing-box.json` |
| compose 项目名 | `goldcage` | `goldcage-work` |
| 端口 | `DESKTOP_PORT`，默认 3000 | 从 3100 起自动分配 |
| 数据卷 | `DATA_VOLUME`（旧安装为 `claudebox-home`） | `desktop-work_config` |
| 主机名、硬件身份、machine-id | 各自随机生成 | 各自随机生成 |

- 镜像是共用的，只构建一次。
- `instances/` 已被 `.gitignore` 排除。
- 每套的 sing-box 配置可以指向宿主机上不同的 SOCKS5 端口。
- 启动脚本保留 `compose.override.yaml`，按需用额外的 `-f compose.dmi.yaml` 加载 DMI 覆盖层。默认工作卷随项目名隔离，旧版已有的全局 `scratch-*` 卷保留但不自动挂载。
- 命令行操作某一套时，带上项目名和 env 文件：`docker compose -p goldcage-work --env-file instances/work/.env up -d`。
