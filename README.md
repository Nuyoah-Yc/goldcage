<p align="center">
  <img src="docs/assets/banner.jpg" alt="GoldCage：晨光照亮雪峰和湖面" width="100%">
</p>

<h1 align="center">GoldCage · 金丝笼</h1>

<p align="center">
  让 AI 编程工具在隔离的 Linux 桌面里工作，用浏览器打开，在网页里管理。
</p>

<p align="center">
  <a href="LICENSE"><img alt="许可：PolyForm Noncommercial 1.0.0，禁止商用" src="https://img.shields.io/badge/license-PolyForm%20Noncommercial-b44b14?labelColor=0a1e46"></a>
  <img alt="支持 Windows、macOS 和 Linux" src="https://img.shields.io/badge/host-Windows%20%7C%20macOS%20%7C%20Linux-174b8e?labelColor=0a1e46">
  <img alt="支持 amd64 和 arm64" src="https://img.shields.io/badge/arch-amd64%20%7C%20arm64-14688a?labelColor=0a1e46">
</p>

<p align="center">
  <a href="#快速开始">快速开始</a> ·
  <a href="docs/usage.md">使用桌面</a> ·
  <a href="docs/remote-desktop-admin.md">管理后台</a> ·
  <a href="#安全须知">安全须知</a> ·
  <a href="#文档">全部文档</a>
</p>

![管理后台：每台桌面的状态、画面和资源占用](docs/assets/console.jpg)

GoldCage 用 Docker 运行完整的 Linux 桌面，里面装好了 Claude、Codex、Antigravity、Gemini 和 Chrome。AI 工具可以在桌面里写代码、执行命令、操作浏览器，而你电脑上的文件和其他程序不在它的活动范围内。

- **与电脑隔开**。新建的桌面默认连不到你的电脑和局域网，也不共享文件夹。
- **在网页里管理**。新增、启动、停止和删除桌面，实时查看状态、画面和资源占用。
- **开箱即用**。应用和命令行工具已经装好，登录自己的账号就能开始。
- **联网可控**。每台桌面单独选择上网方式：填订阅链接并选择节点、使用上游代理，或直连。用前两种时，外网流量和 DNS 都经过代理，断开时不会改走直连。
- **出故障会通知**。桌面异常、代理断开、磁盘不足时，在页面上提醒，并推送到企业微信、钉钉或飞书。
- **数据不丢**。每台桌面的文件存在自己的数据卷里，重建不受影响，可以随时备份和恢复。
- **多人使用**。把桌面分给同事或家人，对方登录后只看到自己的桌面。后台权限按角色分配。

![桌面：预装的 AI 编程工具和浏览器](docs/assets/desktop.jpg)

## 快速开始

### 准备

- **Docker**：Windows 和 macOS 安装 [Docker Desktop](https://www.docker.com/products/docker-desktop/)，Linux 安装 [Docker Engine](https://docs.docker.com/engine/install/) 和 Compose 插件。
- **硬件**：内存建议 16 GB 以上，磁盘至少留出 25 GB。
- **代理**（可选）：支持 SOCKS5 或 HTTP 的代理软件，在 Linux 上要允许局域网连接。能直接访问所需服务时可以不用。

### 安装

1. 下载代码，构建桌面镜像。镜像约 13 GB，通常需要 10 到 30 分钟。

   ```bash
   git clone https://github.com/Nuyoah-Yc/goldcage.git
   cd goldcage
   docker build -t goldcage-desktop:3 desktop
   ```

   下载失败或很慢时，让构建过程走本机代理，把 `7890` 换成你的 HTTP 代理端口：

   ```bash
   docker build --add-host host.docker.internal:host-gateway --build-arg HTTP_PROXY=http://host.docker.internal:7890 --build-arg HTTPS_PROXY=http://host.docker.internal:7890 -t goldcage-desktop:3 desktop
   ```

2. 启动管理后台。第一次会先构建，完成后显示 `admin` 的初始密码。

   | 系统 | 操作 |
   |---|---|
   | Windows | 双击 `windows\admin.bat` |
   | macOS | 双击 `mac/admin.command` |
   | Linux | 运行 `bash linux/admin.sh` |

3. 打开 <http://127.0.0.1:5173>，点右上角「登录」，进入「远程桌面管理」，点「新增桌面」，填好名称和代理后创建。

第一次启动桌面要在线安装 Claude Code，需要几分钟。状态变成「运行中」后，点「打开桌面」就能使用。

只想运行一台桌面、不需要网页后台时，见[用启动脚本部署](docs/scripts.md)。

## 桌面里有什么

| 工具 | 内容 |
|---|---|
| Claude | Claude Desktop、Claude Code、Claude in Chrome 插件 |
| OpenAI | ChatGPT 桌面版（含 Codex）、Codex CLI |
| Google | Antigravity App、Antigravity CLI、Gemini CLI、Chrome |
| 系统 | Ubuntu 26.04 LTS、KDE Plasma、支持中文输入 |

`arm64` 上没有官方 Chrome 时改用 Chromium。登录方法和各应用的说明见[使用桌面](docs/usage.md)。

## 日常使用

| 想做什么 | 怎么做 |
|---|---|
| 更新桌面里的应用 | 双击桌面上的 **Update Apps** |
| 让多台桌面读取同一套硬件信息 | [采集并导入硬件配置](docs/remote-desktop-admin.md#硬件配置)，每台桌面只选一个标识 |
| 备份或恢复 | 桌面详情里的「备份」 |
| 在电脑和桌面之间传文件 | 桌面网页左侧边栏的「文件」 |
| 把桌面给别人用 | 新增用户，角色选「桌面用户」，再编辑桌面，把对方加为「使用人」。见[门户和「我的桌面」](docs/remote-desktop-admin.md#门户和我的桌面) |
| 从手机或其他电脑打开 | 编辑桌面，把「谁可以打开」改为局域网，保存并重启。全部桌面共用 HTTPS 端口 5443 |
| 在外面打开家里的桌面 | 启用虚拟网络服务，新增一个网络，让桌面和自己的设备都加入。见[虚拟网络](docs/remote-desktop-admin.md#虚拟网络) |
| 忘记 `admin` 的密码 | `windows\admin.bat reset-password`，macOS 和 Linux 换成对应脚本 |
| 停止管理后台 | `windows\admin.bat stop`，正在运行的桌面不受影响 |

**升级 GoldCage**：先备份桌面，运行 `git pull`，重新构建桌面镜像，再运行 `windows\admin.bat rebuild`（macOS 和 Linux 换成对应脚本）。最后在网页里重启各台桌面，让新镜像生效。自己另外装的系统软件需要重装，登录状态和文件会保留。

## 安全须知

- **能登录管理后台，就等于能控制这台电脑上的 Docker**。网页默认对局域网开放，连接没有加密。请使用强密码，不要暴露到公网；要从外面使用桌面，请用「虚拟网络」。只想本机访问时，先设置环境变量 `ADMIN_BIND=127.0.0.1` 再启动。
- **两个演示账号的密码是公开的**。`chensy` 和 `wumin` 默认没有权限，建议在「用户管理」里停用或改密码。
- **备份和数据库里有登录状态和密码**。`backups` 文件夹和数据库备份都不要上传或分享。
- **容器不等于虚拟机**。它能防止误操作，但不适合运行恶意程序，在 Linux 上还与宿主机共享内核。详见[安全模型与已知限制](docs/architecture.md#10-安全模型与已知限制)。

## 文档

| 文档 | 内容 |
|---|---|
| [使用桌面](docs/usage.md) | 登录应用、更新、输入法、麦克风、宿主机任务 |
| [网页管理后台](docs/remote-desktop-admin.md) | 状态说明、数据存放、备份恢复、权限、接口 |
| [用启动脚本部署](docs/scripts.md) | 不用网页后台的部署方式、Clash 订阅、多开 |
| [技术架构](docs/architecture.md) | 网络、隔离做法、安全模型和已知限制 |
| [开发说明](docs/development.md) | 目录结构、测试命令 |
| [中文输入丢字](docs/input-drop.md) | 原因、测试数据与修复 |

## 许可证

本仓库 Fork 自 [jidouqie/goldcage](https://github.com/jidouqie/goldcage)，按 [PolyForm Noncommercial 1.0.0](LICENSE) 授权：**源码公开，禁止商用**。

- **可以**：个人学习、研究和爱好使用，非营利机构使用，以及在这些用途内修改和分发。分发时要附上许可证，并保留其中 `Required Notice:` 开头的声明。
- **不可以**：任何商业用途，包括公司内部用于业务。需要商用请向原作者取得授权。

`scaffold-system` 和 `scaffold-vue` 基于一个 MIT 许可的后台脚手架开发，按各自目录里的 `LICENSE` 使用。

仓库里不包含第三方程序。构建镜像和首次启动时，会从官方来源下载 [LinuxServer Webtop](https://docs.linuxserver.io/images/docker-webtop/)、[sing-box](https://github.com/SagerNet/sing-box)，以及 Anthropic、OpenAI 和 Google 的应用。它们各自适用自己的许可证和服务条款，使用时请遵守。
