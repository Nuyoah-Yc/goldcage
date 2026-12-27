# 网页管理后台：远程桌面管理

在网页里创建和管理远程桌面。每台桌面的全部配置存在数据库表 `desktop_instance` 中，容器由后端通过 Docker 接口直接创建，不使用 `.env`，也不需要宿主机上的配置文件。

## 启动与更新

| 操作 | Windows | Linux（macOS 把 `bash linux/admin.sh` 换成 `mac/admin.command`） |
| --- | --- | --- |
| 启动，第一次运行时构建 | 双击 `windows\admin.bat` | `bash linux/admin.sh` |
| 更新代码后重建 | `windows\admin.bat rebuild` | `bash linux/admin.sh rebuild` |
| 停止，桌面继续运行 | `windows\admin.bat stop` | `bash linux/admin.sh stop` |
| 忘记 `admin` 的密码 | `windows\admin.bat reset-password` | `bash linux/admin.sh reset-password` |
| 查看状态、日志 | `docker compose -f compose.admin.yaml ps`、`logs backend` | `bash linux/admin.sh status`、`logs` |

- 初始密码首次启动时随机生成，启动脚本会显示它。自己改过密码后，保存的初始密码立即删除。
- 重置密码会重启后端，为 `admin` 生成新的随机密码，解除登录锁定，并让原来的登录全部失效。正在运行的桌面不受影响。
- 连续输错 5 次密码，账号锁定 10 分钟，两个数值都可以在「参数配置」中修改。用这个账号登录成功过的浏览器单独计数，其他人故意输错密码，不会把你锁在外面；换了新浏览器或清除过 Cookie 时仍会受影响，请等待到期或重置密码。
- 端口 5173 被占用时，先设置环境变量 `ADMIN_PORT` 再启动。
- 网页默认监听 `0.0.0.0`，同一网络的设备可以用这台电脑的局域网 IP 打开。连接是普通 HTTP，登录密码和内容在网络上没有加密，请只在信任的网络里使用；需要跨网络访问时，在前面加一层 HTTPS 反向代理。只想本机访问时，设置 `ADMIN_BIND=127.0.0.1` 再启动。
- 脚手架自带两个演示账号 `chensy` 和 `wumin`，密码是公开的 `admin123`，默认没有任何菜单权限。对局域网开放后，建议在「用户管理」中停用或改密码，并且不要给它们授权。
- 新建用户的初始密码在首次启动时换成随机值，可在「参数配置」中查看和修改。
- 全部桌面共用一个 HTTPS 端口 5443，见[打开桌面的地址](#打开桌面的地址)。
- 构建时连不上外网，多半是本机代理软件的虚拟地址段与 Docker 网络冲突。Docker Desktop 用户可以先设置 `BUILD_PROXY=http://http.docker.internal:3128`，`admin.bat` 已默认这样做。国内网络还可以设置 `MAVEN_MIRROR_URL` 和 `NPM_REGISTRY`，写法见 `compose.admin.yaml`。
- 桌面备份默认存在项目目录的 `backups` 文件夹。换位置时，设置环境变量 `ADMIN_BACKUP_DIR`（绝对路径）再启动。
- 数据在 `goldcage-admin_postgres-data` 和 `goldcage-admin_backend-data` 两个数据卷里。桌面的登录密码、代理密码、订阅链接、钥匙环口令和虚拟网络的设备密钥以明文存在数据库中，请像保护 `.env` 一样保护数据库和它的备份。

## 门户和「我的桌面」

打开后台的网址，看到的是门户首页，介绍桌面怎么用。登录后，有后台菜单的账号进入后台，其他账号进入「我的桌面」。

| 页面 | 地址 | 谁能看到 |
| --- | --- | --- |
| 门户首页 | `/`，已登录时用 `/portal` | 所有人，不需要登录 |
| 我的桌面 | `/my` | 登录后都能打开，只显示分配给自己的桌面 |
| 管理后台 | 各个菜单的地址 | 角色有相应菜单的账号 |

把桌面交给别人用：

1. 在「用户管理」新增用户，角色选「桌面用户」。这个角色没有任何后台菜单。
2. 在「远程桌面管理」编辑桌面，把对方加为「使用人」。一台桌面可以有多个使用人，他们看到的是同一个画面。
3. 对方要从其他设备打开时，把「谁可以打开」设为局域网。
4. 把后台的网址、账号和初始密码告诉对方。

使用人可以打开、启动、停止和重启自己的桌面，查看画面和 CPU、内存占用，不需要给角色授权。不能新建、删除、修改配置或备份，也看不到代理、备注和原始错误。桌面正在备份时，使用人不能停止它。

- **移除使用人**后，对方立即看不到这台桌面。同时会换掉桌面的登录密码，因为对方可能记下了旧密码。新密码在重启后生效，重启前拿着旧密码的人仍能打开，所以请尽快重启。
- **停用或删除账号**只会让对方无法登录后台，不会更换桌面密码。要彻底收回，请先移除使用人，再重启桌面。
- 管理员自己的「我的桌面」也只显示分配给自己的桌面，从右上角头像进入。

## 打开桌面的地址

桌面自己不占用端口，都由 `entry` 服务统一转发，用路径里的桌面标识区分。点「打开桌面」会自动使用正确的地址：

| 在哪里打开 | 地址 | 能打开的桌面 |
| --- | --- | --- |
| 同一网络的其他设备 | `https://局域网IP:5443/桌面标识/` | 访问范围是「局域网」的桌面 |
| 运行 Docker 的这台电脑 | `http://127.0.0.1:5444/桌面标识/` | 全部桌面 |
| 任何地方，已加入同一个虚拟网络的设备 | `https://虚拟网络地址:3001/桌面标识/` | 加入了虚拟网络的桌面，见[虚拟网络](#虚拟网络) |

- 防火墙只需要放行 5443。5444 只监听 `127.0.0.1`，其他设备连不上。端口被占用时，设置 `ADMIN_DESKTOP_PORT`、`ADMIN_DESKTOP_LOCAL_PORT` 再启动。
- 其他设备必须用 HTTPS：浏览器不允许在普通 HTTP 下解码画面，会黑屏并提示 `requires a secure connection (HTTPS)`。证书是自签名的，首次打开时浏览器会提示不安全，确认一次后所有桌面都能用。证书保存在数据卷 `goldcage-admin_entry-certs` 里，更新后不变。
- 停止或更新管理后台时 `entry` 保持运行，打开着的桌面不会断开。只有更新 `entry` 自己时，网页连接会断开一下，桌面里的程序不受影响。
- 全部桌面共用一个地址，浏览器会把它们当成同一个网站。如果一台桌面被入侵，它的网页可能影响同一个浏览器里打开的其他桌面。所以不要把互不信任的人用的桌面放在同一套后台里。管理后台使用单独的端口，不受影响。
- 升级到统一入口之前创建的桌面，在重启之前仍使用原来的端口，重启后改用上面的地址，旧地址失效。

## 上网方式

每台桌面单独设置，在新增或编辑桌面的「访问与网络」里选择：

| 方式 | 说明 |
| --- | --- |
| 订阅 | 填机场的 Clash 或 V2Ray 订阅链接，选择节点。每台桌面有自己的订阅和节点，互不影响 |
| 上游代理 | 填已有的 SOCKS5 或 HTTP 代理，如宿主机上的代理软件 |
| 直连 | 不经过代理，网站会看到本机的公网 IP |

使用订阅：

1. 粘贴订阅链接，点「读取节点」。后台用临时容器下载订阅并测试每个节点，通常几秒完成，最长约一分钟。链接有问题时直接说明原因。
2. 选择节点。「自动选择」使用延迟最低的节点，它断开时换到其他可用的节点。选了具体节点就一直用它，连不上，或者更新订阅后它不在里面了，桌面就断网，不会换到别的节点。它恢复后，桌面约半分钟内自动恢复上网。
3. 保存。只换节点时立即生效，不用重启；换了链接或上网方式，要重启桌面才生效。

桌面运行时，详情里显示当前节点和延迟、可用节点数、流量、到期时间和上次更新的时间。流量和到期时间由机场提供，没有提供时不显示。在那里也可以换节点、重新测速和更新订阅。订阅每 12 小时自动更新，节点每 10 分钟测速一次。

- 链接必须以 `https://` 开头。拿到链接的人可以使用整个订阅，所以保存后页面只显示域名，操作日志和报错里也不出现完整链接。编辑时留空表示不修改。
- 订阅由这台电脑直接下载，不经过代理。下载不了时，运行中的桌面继续使用原来的节点；启动时还没有节点的桌面可以打开，但不能上网，卡片上会说明；mihomo 会自己重试，下载成功后仍使用选定的节点。
- 只使用订阅里的节点，不使用其中的分流规则。桌面的全部外网流量都走选定的节点。
- 有些机场的节点地址只是代号，要按订阅自带的 `hosts` 换成真正的服务器。后台会自动处理，只采用节点用得到的条目；订阅更新后约半分钟内跟着更新。
- 第一次使用订阅时要下载 mihomo 镜像，约 40 MB。每台使用订阅的桌面多一个容器，占用几十 MB 内存。

## 虚拟网络

不在同一个局域网时，可以用 [ZeroTier](https://www.zerotier.com/download/) 把自己的电脑、手机和桌面放进同一个虚拟网络，在任何地方直接打开桌面，不需要公网 IP，也不用在路由器上开端口。

虚拟网络服务默认不启动。要用时，先在项目目录运行一次下面的命令，之后它会随 Docker 自动启动：

```bash
docker compose -f compose.admin.yaml up -d --wait zerotier
```

1. 在「虚拟网络」里新增一个网络。网段留空会自动选择。
2. 新增桌面时会默认加入。已有的桌面在编辑时选择，保存后立即生效，不用重启；接入后还没有重启过的桌面，要重启一次才会加入。
3. 在要使用桌面的设备上安装 ZeroTier，用页面上的网络 ID 加入。
4. 回到「虚拟网络」刷新，批准这台设备。也可以用「添加设备」提前登记设备 ID，设备一加入就能用。
5. 在桌面详情或「我的桌面」里，点虚拟网络一栏的「打开」。证书是自签名的，每台桌面首次打开时浏览器会提示不安全。

需要知道的事：

- **能打开后台不等于能打开桌面**。是否能连上，看打开网页的那台设备有没有加入并得到批准，和登录的是哪个账号无关。
- **已批准的设备能连接桌面监听的全部端口**，不只是网页。网页仍然要输入登录密码；在桌面里自己启动的其他服务要自己设密码。关闭「需要批准」后，任何人只要知道网络 ID 就能加入。
- **只能从设备连接桌面**。桌面不能反过来连接虚拟网络里的设备，「访问宿主机」打开时也一样。
- **虚拟网络的流量不经过桌面的上游代理**。ZeroTier 直接使用本机网络，它的服务器和网络里的其他设备能看到本机的公网 IP。桌面里的程序上网仍然全部经过代理。
- 两端能直接连通时速度取决于各自的带宽；路由器不支持时会经 ZeroTier 的服务器中转，明显变慢。
- 设备的「在线」表示最近几分钟内联系过虚拟网络服务，关机后不会马上变成离线，服务刚重启时也可能暂时显示离线。
- 网段创建后不能修改。桌面使用网段前面的固定地址，其他设备从后一半自动分配。
- 停止或更新后台时，虚拟网络服务保持原样。要更新它，再运行一次上面的命令；不再使用时，运行 `docker compose -f compose.admin.yaml stop zerotier`。它停止后，已经连上的设备可以继续使用一段时间，但不能加入新设备。
- 网络和设备保存在数据卷 `goldcage-admin_zerotier-data` 里，不在数据库中。丢失后网络 ID 会全部改变，设备要重新加入。
- ZeroTier 控制器从 1.16 起只允许非商业使用，所以默认不启动。公司、政府和非营利组织的使用，以及集成进其他产品或服务（免费的也算），都属于商业使用。启用前请阅读它的[许可证](https://github.com/zerotier/ZeroTierOne/blob/main/nonfree/LICENSE.md)。

## 状态说明

状态每次都从 Docker 读取，用命令行或其他工具启停容器，页面也会同步变化。

| 状态 | 含义 |
| --- | --- |
| 未创建 | 数据库里有配置，还没有容器。点「启动」时创建 |
| 启动中 | 正在创建或等待就绪，卡片上显示当前步骤。首次启动要在线安装 Claude Code，通常需要一到几分钟，可以随时取消 |
| 运行中 | 网关和桌面都通过健康检查，网页已确认要求登录 |
| 异常 | 有一个容器退出、没有响应或被删除（包括订阅代理），或网关单独重启过导致桌面断网。卡片上说明原因，重启桌面即可恢复 |
| 已停止 | 容器还在，再次启动会直接复用 |
| 备份中 | 桌面已关闭，正在保存数据，完成后恢复原来的运行状态。点「停止」可以放弃这次备份，桌面保持关闭 |
| 恢复中 | 正在用备份覆盖数据，不能中途取消 |

- **配置已修改，重启后生效**：保存配置不会打断正在运行的桌面。编辑时选了「保存后立即重启」的，也只在改动确实需要重启时才重启，只改名称和备注不会。重启时按新配置重建容器，数据卷和目录不变。安装在容器系统目录里的软件会随重建丢失，这与原来修改 `.env` 后重新创建容器相同。
- **镜像已更新，重启后使用新版本**：全部桌面共用一个镜像（默认 `goldcage-desktop:3`），重新构建后出现这条提示。
- Docker 重启后，如果网关起来了而桌面没有，后端启动约 20 秒后会自动恢复。主动停止的桌面不会被拉起。
- 网关运行中异常退出时，Docker 会自动拉起它，但桌面仍连着失效的旧网络，网页和外网都不通。后端每 30 秒检查一次，连续两次发现后自动重启桌面。

## 硬件配置

每台桌面只需选择一个硬件配置标识。可以在「远程桌面管理 → 编辑 → 基本设置」选择内置示例 `office`，保存并重启桌面。选「默认」时沿用原有桌面环境。

原有 Docker 桌面使用硬件查询功能前，按[升级说明](../README.md#日常使用)重新构建桌面镜像和管理后台。桌面镜像不支持硬件配置时，后台不允许保存标识。

### 采集并导入

1. **在要采集的电脑上运行工具。** Windows 双击 [windows/collect-hardware.bat](../windows/collect-hardware.bat)，文件保存在项目根目录，名为 `hardware-数字-数字.json`。也可以在项目根目录用命令行生成指定文件。

   | 系统 | 命令 |
   | --- | --- |
   | Windows PowerShell | `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\hardware\collect.ps1 -OutputFile .\hardware.json` |
   | Linux（需要 Python 3 和 lsblk） | `python3 tools/hardware/collect.py --output hardware.json` |

   省略输出文件参数会把 JSON 打印到终端。工具不会覆盖已有文件，也不会自动上传数据。

2. **在「系统管理 → 参数配置」点「导入硬件配置」。** 选择文件，填一个新标识，例如 `lab01`。核对内容，保存后后台会创建参数 `desktop.hardware.lab01`。标识限 1 到 64 个英文字母、数字、下划线或短横线，首位为字母或数字，不区分大小写。
3. **在「远程桌面管理」新增或编辑桌面。** 「基本设置」中只需选择硬件配置标识 `lab01`。保存后启动或重启这台桌面。其他桌面可以选同一标识。

以后更新硬件信息，编辑原参数，点「从文件读取」后保存即可。有变化时，引用这份配置的桌面会提示重启，运行中的桌面继续使用旧配置。改选「默认」并重启即可解除关联。仍有桌面引用时不能删除参数。硬件配置由后台数据库管理，恢复桌面数据卷不会恢复系统参数。

采集范围包括 CPU 型号和核数、主板、系统盘或第一块固定硬盘、内存、网卡、显卡和显示器。设备或驱动未提供的数据可能显示为 `Unknown` 或缺省。混合架构的 CPU 会单独记录逻辑处理器总数。Linux 优先使用本机的 `pci.ids` 查型号，显示器分辨率取第一个可用模式。

**同一桌面的使用人和程序都能读取配置。** 采集器不导出主机名、IP、MAC、UUID 和设备序列号。导入前请核对文件，避免在配置中放入私人信息或密钥。

### 让桌面里的程序直接读取

关联标识并重启后，后台只向该桌面写入只读配置，网关不会收到配置。普通用户、图形应用和脚本都能使用以下路径，无需后台密码。

| 环境变量 | 路径 | 适合读取的内容 |
| --- | --- | --- |
| `GOLDCAGE_HARDWARE_FILE` | `/etc/goldcage/hardware.json` | 完整 JSON，包括网卡、显卡和显示器型号列表 |
| `GOLDCAGE_HARDWARE_ROOT` | `/run/goldcage-hardware` | Linux 目录结构的静态快照，含 CPU 拓扑、主板、磁盘和可选的内存总量 |

例如，Python 程序可以直接加载 JSON。未关联标识的桌面不设置这两个变量。

```python
import json
import os
from pathlib import Path

path = os.getenv("GOLDCAGE_HARDWARE_FILE")
hardware = json.loads(Path(path).read_text(encoding="utf-8")) if path else {}
```

如果现成的软件支持从其他目录读取硬件信息，用 `box-hardware run 程序名 [参数...]` 启动该程序即可。它仅为目标进程及其子进程设置 `HOST_PROC`、`HOST_SYS`、`HWLOC_FSROOT` 和 `HWLOC_COMPONENTS`。例如使用 gopsutil 的程序能读取 CPU 型号和内存总量，装有 hwloc 工具时可用 `box-hardware run lstopo-no-graphics` 查看拓扑。

快照只用于读取静态规格。它不包含实时负载、可用内存、进程列表或完整的网络状态。请勿用它启动依赖这些数据的监控、调度或资源分配程序。直接查询内核、CPU 指令或实际驱动的程序仍会得到运行环境的数据。

### 在 Docker 桌面终端中查询

| 命令 | 读取内容 |
| --- | --- |
| `box-hardware` | 整机硬件配置摘要 |
| `box-hardware --json` | 后台提供的配置，供脚本读取，保留中文原文 |
| `box-hardware networkAdapters` | 网卡型号，每行一项。也可查询 `monitors`、`gpuModels` 或 `memoryMb` |
| `lscpu` | CPU 型号、物理核心与逻辑处理器数 |
| `lsblk -d -o NAME,MODEL,SIZE,SERIAL` | 一块硬盘的型号和容量，设备名为 `sda`，未提供序列号时为空 |
| `dmidecode -t baseboard` | 主板信息。该工具会将非 ASCII 字符显示为点号 |

后三个命令在桌面的交互式 Bash 中通过别名读取配置。脚本、其他 Shell 或 `docker exec` 可调用 `box-hardware lscpu -J`、`box-hardware lsblk -bJ`、`box-hardware dmidecode -t baseboard`，也可直接读取 `/etc/goldcage/hardware.json`。

硬件配置不会改变实际 CPU 和内存配额、磁盘空间或显示分辨率，也不会创建网卡或 GPU。已有 DMI 覆盖层的主机会同步主板字段。

## 故障告警

后台每 30 秒巡检一次，不需要有人开着页面。问题持续约一分半没有好转才告警，自动恢复和正常重启期间的短暂异常不会打扰你。没有恢复的数量显示在右上角的铃铛上，全部记录在「系统监控 → 故障告警」，已恢复的保留 180 天。

| 类型 | 什么时候告警 |
| --- | --- |
| 桌面异常 | 桌面或网关退出、没有响应，启动、重启、备份等操作失败，或没有人操作却超过 10 分钟没有就绪。自己停止的桌面不算 |
| 桌面无法上网 | 从运行中的桌面访问公网失败，多半是上游代理或订阅的节点断开。每 5 分钟检测一次，可以在设置里关闭 |
| 桌面网页打不开 | `entry` 服务没有运行，或没有接通桌面的网络 |
| 磁盘空间不足 | Docker 数据所在的磁盘或备份所在的磁盘，剩余低于设定值，默认 20 GB |
| Docker、Redis、数据库连不上 | 数据库断开期间记录写不进去，会先推送，恢复后补一条记录 |

在「故障告警」页面点「告警设置」，可以推送到企业微信、钉钉、飞书的群机器人，或自定义地址。发生和恢复各通知一次，同时出现的合成一条；没有送达的会逐渐拉长间隔重试，约 4 小时后放弃。

- 保存前可以先发送测试消息。钉钉机器人的安全设置选「自定义关键词」时填「告警」。
- 推送地址相当于往群里发消息的钥匙，保存后不再显示，也不写入操作日志；它以明文存在数据库里，和其他密码一样要保护好数据库。
- 自定义地址收到的是 JSON：`text` 为文字内容，`alerts` 为每条告警的 `kind`、`title`、`target`、`detail`、`startedAt`、`resolvedAt`。
- 推送先直接连接，连不上时改走 Docker Desktop 自带的代理。Linux 上需要代理时，设置环境变量 `ALERT_PROXY=主机:端口` 再启动。
- **后台自己停止、电脑关机或断网时发不出告警**。需要覆盖这种情况时，用另一台设备上的监控工具定期访问 `http://后台地址:5173/api/health`：正常返回 200，数据库或 Redis 连不上时返回 503。

## 数据存放

每台桌面只有一个 Docker 数据卷，自动创建，不需要设置，也不与宿主机共享文件夹。登录状态、浏览器资料和所有文件都在里面，重建容器不会丢失。桌面里的 `/workspace/code`、`/workspace/Downloads`、`/workspace/Desktop` 和 `/skills` 链接到数据卷的 `workspace` 和 `skills` 目录。

以前分开存放的目录，会在桌面下一次重建容器时自动合并进数据卷，原来的数据卷和宿主机文件夹保持不变，确认无误后可以自行删除。

要在电脑和桌面之间传文件，打开桌面网页，用左侧边栏里的「文件」。

## 备份与恢复

在桌面详情的「备份」里操作。

- **备份内容**：桌面的全部文件和登录状态，以及钥匙环口令。安装在容器系统目录里的软件不在其中。
- **备份时桌面会关闭**，避免浏览器等程序的数据只写了一半。原来在运行的，完成后自动启动，备份失败也一样。重新启动时，尚未生效的配置和镜像会一并生效。
- **恢复会清空现有数据**，换成备份里的内容。开始前会完整检查一遍备份，文件损坏时不会动现有数据。
- 桌面删除后，备份仍然保留。新建一台桌面，在它的「备份」里打开「显示其他桌面的备份」，就能恢复过去，也可以用来换电脑。

每份备份是 `backups` 下的一个文件夹，`backup.json` 是说明，`config.tar.gz` 是数据。清单直接读取这些文件夹，不依赖数据库：重装 Docker 或换电脑后，把文件夹放回备份目录，页面里就会重新出现。旧版备份按目录分成几个压缩包，恢复时会一并放进数据卷。

> 备份里有登录状态和钥匙环口令，拿到它的人可以直接使用里面的账号。不要上传到网盘或代码仓库，`backups` 已加入 `.gitignore`。

不经过网页手动恢复时，先停止桌面，再把压缩包解到数据卷（数据卷名见详情的「配置」）：

```bash
docker run --rm -v 数据卷名:/config -v "$PWD/backups/备份文件夹:/bak:ro" alpine sh -c 'find /config -mindepth 1 -delete; tar xzf /bak/config.tar.gz -C /'
```

## 删除范围

| 选项 | 容器 | 数据卷 |
| --- | --- | --- |
| 只移出管理（仅限接入后还没重建过的桌面） | 保留 | 保留 |
| 删除容器，保留数据 | 删除 | 保留 |
| 删除容器和数据卷 | 删除 | 删除，只能从备份找回 |

已有的备份始终保留。选择保留数据后，新增桌面时会多出「数据」一项，可以接着使用原来的登录状态和文件。

## 接入用启动脚本创建的桌面

「接入已有桌面」会从正在使用的容器读取访问范围、登录密码、代理、资源上限、数据卷和钥匙环口令，写入数据库。过程中只读不写，桌面不会重启。

- 接入后可以直接启停。修改配置并重启时，后端会移除原来的 Compose 容器，按数据库的配置重建，改用统一入口，原来的端口不再使用。用户数据的数据卷沿用原来的，其余目录合并进来；用户数据原来在宿主机文件夹时，复制到新的数据卷。
- 接入后不要再运行 `start` 脚本或 `docker compose up`，否则会再创建一套容器并争用端口。
- 使用内置 Mihomo 容器（`COMPOSE_PROFILES=mihomo`）的桌面，上游代理地址是只在原项目内可用的 `mihomo`。重建前请先改成订阅，或宿主机、局域网上的代理。`MIHOMO_WINDOWS=1` 的独立模式不受影响，但仍需用原来的脚本启动 Mihomo。

## 网络与隔离

每台桌面由网关和桌面两个容器组成，使用订阅或加入虚拟网络时各再多一个，使用各自独立的 Docker 网络：

- **网关**：sing-box 用 TUN 接管全部流量并转发到上游代理，拥有 `NET_ADMIN`。
- **桌面**：共用网关的网络，没有任何额外能力，不挂载 `docker.sock`。
- **订阅代理**：只有使用订阅的桌面才有。mihomo 下载订阅、测速并连接节点，网关把它当作上游代理。没有节点可用，或选定的节点不在订阅里时拒绝连接，不会改走直连或别的节点。它的控制接口只监听容器自己的 `127.0.0.1`，桌面和其他容器都连不上，后端用在容器内执行命令的方式访问。
- **虚拟网络**：运行 ZeroTier，把设备发来的连接转给桌面，拥有 `NET_ADMIN`。它有自己的网络，只转发这一个方向，网关的规则不需要为它放行。它出问题时，桌面的其他功能不受影响。

每个容器各自最多创建 16384 个进程和线程，防止失控的程序拖垮整台宿主机。升级前创建的桌面，下次启动或重启时生效。

这些容器都不映射宿主机端口。后端把 `entry` 接入每台桌面的网络来转发网页，桌面之间仍然互不相通；`entry` 不在后台的网络里，接触不到数据库和后端。「仅本机」的桌面在局域网端口上查不到，所以从其他设备打不开。

「访问宿主机」关闭时，网关加载一组 nftables 规则：除了 sing-box 自己的连接和网页访问的回包，其他流量不能绕过 TUN。同时 sing-box 拒绝访问局域网地址。桌面没有 `NET_ADMIN`，改不了这些规则。

使用订阅并允许「访问宿主机」时，局域网地址由网关直接连接，其他流量仍走节点。

代理地址填域名时，由网关直接向 `1.1.1.1` 查询，不经过代理。开着 TUN 模式且使用虚拟地址（fake-ip）的代理软件可能让这个域名解析到容器连不上的地址，这时请改填 IP 或 `host.docker.internal`。

## 权限

超级管理员拥有全部权限。其他角色在「角色管理」中授权，并受数据权限限制：只能看到和操作数据范围内的人创建的桌面，实时推送也按此过滤。

| 权限码 | 说明 |
| --- | --- |
| `desktop:instance:list` | 查看桌面列表、配置和实时状态 |
| `desktop:instance:add` / `edit` / `remove` | 新增、编辑、删除。读取订阅的节点需要新增或编辑权限，换节点需要编辑权限 |
| `desktop:instance:operate` | 启动、停止、重启、网络检测，订阅的测速和更新 |
| `desktop:instance:connect` | 打开桌面、查看登录密码，每次都记入操作日志 |
| `desktop:instance:screen` | 查看画面预览 |
| `desktop:instance:log` | 查看容器日志 |
| `desktop:instance:adopt` | 接入已有桌面 |
| `desktop:instance:backup` | 备份、恢复和删除备份 |
| `network:virtual:list` | 查看虚拟网络和里面的设备 |
| `network:virtual:add` / `edit` / `remove` | 新增、编辑、删除网络。还有桌面在使用时不能删除 |
| `network:virtual:device` | 批准、停用、修改和移除设备 |
| `alert:record:list` | 查看故障告警。关于桌面的只能看到数据范围内的，磁盘等公共问题都能看到 |
| `alert:setting:edit` | 设置告警推送和阈值 |
| `desktop:instance:assign` | 分配使用人，只能选数据范围内的账号 |

虚拟网络不受数据权限限制，有权限的人能看到全部网络和设备。让桌面加入或退出网络，用的是新增和编辑桌面的权限。

「我的桌面」不使用权限码，只看桌面有没有分配给当前账号。

除超级管理员外，任何人都不能授予自己没有的权限：编辑角色、给用户分配角色、调整部门和重置密码都按此检查。权限标识只能由超级管理员修改。

桌面不能共享宿主机文件夹，也不能指定其他镜像。

## 接口

前缀 `/api/desktop`，返回格式与其他接口一致。

| 方法与路径 | 说明 |
| --- | --- |
| `GET /instances` | 分页列表，`keyword`、`status` 筛选；每行的 `runtime` 为实时状态，不含密码 |
| `GET /instances/export` | 导出 Excel |
| `GET /instances/options` | 桌面镜像是否已构建、可以继续使用的数据、可以加入的虚拟网络（服务不可用，或没有新增和编辑桌面的权限时为空）、新增时的默认值 |
| `POST /instances` | 新增，`start` 为 true 时立即启动 |
| `PUT /instances/{id}` | 修改，未传的字段保持原值。返回 `restartRequired`，说明是否要重启才生效 |
| `DELETE /instances/{id}?scope=` | 删除，`scope` 为 `RECORD`、`CONTAINER`（默认）或 `DATA` |
| `POST /instances/{id}/start`、`stop`、`restart` | 提交操作后立即返回，进度看实时状态 |
| `POST /instances/{id}/connection` | 登录信息 |
| `POST /instances/{id}/network-check` | 从桌面内访问公网，返回是否可用和耗时 |
| `POST /subscription/preview` | 保存之前读取订阅，返回节点、延迟和流量。`url` 为新链接；不传时用桌面 `id` 已保存的 |
| `GET /instances/{id}/subscription` | 正在使用的节点、各节点的延迟和流量；桌面没有在运行，或没有使用订阅时为空 |
| `POST /instances/{id}/subscription/test`、`refresh` | 重新测速，重新下载订阅；完成后返回最新状态。测速最多等 12 秒，`untested` 是还没有新结果的节点数 |
| `GET /instances/{id}/logs?target=&tail=` | 日志，`target` 为 `desktop`、`gateway` 或 `network` |
| `GET /instances/{id}/screen` | 当前画面缩略图（JPEG） |
| `POST /instances/{id}/backup` | 备份，`remark` 可选；提交后立即返回 |
| `POST /instances/{id}/restore` | 用 `backup` 指定的备份覆盖现有数据 |
| `GET /backups`、`DELETE /backups/{key}` | 备份清单，删除备份 |
| `GET /runtime`、`GET /runtime/stream` | 当前状态，以及持续推送（SSE） |
| `GET /adoption`、`POST /adoption` | 可接入的桌面，执行接入 |

新增和修改桌面时，`userIds` 是使用人的用户主键，整体替换，不传表示不变；`networkId` 是要加入的虚拟网络，空字符串表示退出。

上网方式用 `proxyType` 设置，取值为 `subscription`、`socks5`、`http` 或 `direct`；使用订阅时传 `subscriptionUrl` 和 `proxyNode`，`proxyNode` 为空字符串表示自动选择。换节点也用修改接口，只传 `proxyNode` 即可。

创建时可传 `{"name":"实验桌面","hardwareKey":"lab01","start":true}`。编辑时不传 `hardwareKey` 则保留原标识，传空字符串解除关联。新增、修改硬件参数沿用 `/api/system/configs` 的权限，参数值为采集器生成的 JSON，最多 8192 个字符。桌面列表只返回标识。

「我的桌面」的前缀是 `/api/my/desktops`，登录即可访问，只能操作分配给自己的桌面。

| 方法与路径 | 说明 |
| --- | --- |
| `GET /`、`GET /stream` | 自己的桌面和状态，以及持续推送（SSE） |
| `POST /{id}/start`、`stop`、`restart` | 启动、停止、重启 |
| `POST /{id}/connection` | 打开桌面用的登录信息，记入操作日志 |
| `GET /{id}/screen` | 当前画面缩略图（JPEG） |

虚拟网络的接口前缀是 `/api/networks`，后端再调用 ZeroTier 控制器的接口。

| 方法与路径 | 说明 |
| --- | --- |
| `GET /` | 虚拟网络服务的状态，以及全部网络 |
| `POST /`、`PUT /{id}`、`DELETE /{id}` | 新增、修改、删除。`approval` 表示新设备是否要批准，`subnet` 只能在新增时指定 |
| `GET /{id}/devices` | 分页列表，`keyword`、`state`（`pending` 等待批准、`approved` 已批准）筛选 |
| `PUT /{id}/devices/{deviceId}` | 批准、停用、改名称和固定地址；设备还没有加入过时提前登记 |
| `DELETE /{id}/devices/{deviceId}` | 移除 |

故障告警的接口前缀是 `/api/alerts`：`GET /` 分页列表，用 `state`（`open` 未恢复、`resolved` 已恢复）、`kind`、`keyword`、`startDate`、`endDate` 筛选；`GET /open` 未恢复的数量和最近几条；`GET /setting`、`PUT /setting` 读取和修改设置，`POST /setting/test` 发送测试消息。

桌面镜像、网关镜像、订阅代理镜像、虚拟网络镜像，以及新增桌面时的默认代理和内存在「参数配置」中修改，键名以 `desktop.` 开头。镜像由全部桌面共用，修改桌面、网关和订阅代理镜像后，用到它的桌面会提示重启生效，虚拟网络镜像会自动更换。

## 代码位置

| 内容 | 位置 |
| --- | --- |
| 建表、菜单、参数 | `scaffold-system/scaffold-modules/src/main/resources/db/migration/V202612251800__desktop_instance.sql` |
| 后端模块 | `scaffold-system/scaffold-modules/src/main/kotlin/com/scaffold/modules/desktop` |
| 配置换算成容器参数 | `service/DesktopSpecs.kt`，环境变量与根目录 `compose.yaml` 对应，两边要同步修改 |
| 启停流程、自动恢复 | `service/DesktopOperator.kt` |
| 订阅 | 读取节点、测速、切换在 `service/DesktopSubscriptions.kt`，状态和报错的说明在 `domain/Subscriptions.kt`，mihomo 配置在 `service/DesktopSpecs.kt` |
| 统一入口 | 转发规则在根目录 `entry`，接入网络和生成地址在 `service/DesktopEntry.kt` |
| 虚拟网络 | 网络和设备在 `scaffold-modules/.../modules/network`，其中 `service/ZeroTierController.kt` 调用控制器；桌面的加入和退出在 `service/DesktopNetwork.kt`；前端在 `scaffold-vue/src/modules/network` |
| 备份与恢复 | `service/DesktopBackups.kt` |
| 实时状态与推送 | `service/DesktopMonitor.kt` |
| Docker 接口 | `engine/DockerContainerEngine.kt` |
| 故障告警 | `scaffold-modules/.../modules/alert`：检查项在 `service/AlertInspector.kt`，发生与恢复的判断在 `service/AlertTracker.kt`，推送在 `service/AlertNotifier.kt`；前端在 `scaffold-vue/src/modules/alert` |
| 使用人和「我的桌面」 | 表 `desktop_user`，`service/MyDesktopService.kt`，下发的内容在 `domain/MyDesktops.kt` |
| 前端页面 | `scaffold-vue/src/modules/desktop`，门户和「我的桌面」在 `scaffold-vue/src/views/portal` |
| 测试 | `scaffold-modules/src/test`、`scaffold-admin/src/test/.../DesktopApiTest.kt` 和 `MyDesktopApiTest.kt`（用内存版引擎，不创建真实容器）、`VirtualNetworkApiTest.kt`（连接真实的 ZeroTier 控制器容器）、`scaffold-vue/src/modules/desktop/__tests__` |

本机开发时后端连接本机 Docker：Windows 用命名管道，其他系统用 `/var/run/docker.sock`。需要连接别处时设置 `scaffold.desktop.docker-host`。打开桌面需要统一入口，用 `docker compose -f compose.admin.yaml up -d entry` 单独启动。虚拟网络需要一个 ZeroTier 控制器，用 `ZEROTIER_URL` 和 `ZEROTIER_TOKEN_FILE` 指定它的接口地址和令牌文件；不设置时，「虚拟网络」提示服务不可用，其他功能照常。`security/chromium-seccomp.json` 在后端资源目录里有一份副本，单元测试会核对两份是否一致。
