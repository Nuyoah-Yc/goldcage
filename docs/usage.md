# 使用桌面

适用于网页管理后台和启动脚本创建的桌面。

## 登录各个应用

镜像里没有任何账号，第一次使用时在桌面里分别登录。各账号需要遵守对应服务的使用条款。

| 应用 | 怎么开始 |
|---|---|
| Claude Desktop | 双击 **Claude**。写代码用里面的 Code 标签页，可以选「本地」 |
| Claude Code | 双击 **Claude Code (Chrome)**，或在终端运行 `claude` |
| Codex | 双击 **Codex (ChatGPT)**，登录后选择 **Codex**。命令行用 **Codex CLI** |
| Google Antigravity | 双击 **Antigravity App**，或在终端运行 `agy`，适用于个人 Google 账号 |
| Gemini | 命令行运行 `gemini`，需要 API 密钥或 Vertex AI。只聊天时双击 **Gemini (Web)** |
| Chrome | 自动安装 **Claude in Chrome** 插件，语言固定为英文 |

代码放在 `/workspace/code`，各个命令行入口都从这里打开。不要把密钥写进项目源码。

第一次使用后，在终端运行 `box-check`，可以查看出口 IP、DNS、时区和语言是否符合预期。

## 更新应用

双击桌面上的 **Update Apps**，会更新 Claude、ChatGPT、Antigravity、浏览器和四个命令行工具。

更新写在容器里，桌面重建后会回到镜像内的版本，再运行一次即可。Claude Code 装在数据卷里，不受影响。

## 传文件

打开桌面网页，用左侧边栏里的「文件」。

## 中文输入

直接用自己电脑上的输入法，桌面里不需要安装。

程序繁忙时，Chrome 和 Claude 桌面版可能丢字。镜像里的 `keysync` 模块修复了这个问题。如果总是某几个字打不进去，重启那个程序即可。原因和测试数据见[中文输入丢字](input-drop.md)。

## 麦克风和摄像头

默认关闭，可以在网页侧边栏手动打开。想让程序用到时自动询问，在网页管理后台的「显示与设备」里打开；用启动脚本时，在 `.env` 设置 `SELKIES_MICROPHONE_ON_START=demand` 和 `SELKIES_WEBCAM_ON_START=demand`，再重新创建桌面。

授权后，桌面里的程序就能录音录像，不用时请在浏览器的网站设置里收回。从其他设备访问时需要 HTTPS，浏览器不允许普通 HTTP 网页使用这些设备。

## 显示与快捷键

- **清晰度**。Mac Retina 等高分屏选 2 倍缩放，1080p 屏选 1 倍。
- **多块显示器**。窗口在不同屏幕之间拖动时，桌面分辨率保持不变。
- **macOS 的 `Cmd+W`** 会先关掉浏览器窗口。可以在网页侧边栏进入全屏，或直接用 `Ctrl+W`。也可以在 Chrome 里把桌面网页安装为应用，再到「系统设置 → 键盘 → 键盘快捷键 → App 快捷键」给它的「关闭窗口」换一个组合键。

## 做不到的事

- **Claude Cowork** 需要嵌套虚拟化，容器里不能用，可以改用 Claude Code。
- 没有显卡直通。网页的 WebGL 由 CPU 渲染，能用但较慢。
- 系统级软件装在容器里，桌面重建后会丢失。

其他限制见[技术架构](architecture.md#10-安全模型与已知限制)。

<a id="hostrun"></a>
## 可选的宿主机任务（hostrun）

让桌面调用宿主机上事先授权的脚本，默认关闭。网页管理后台创建的桌面，需要先在编辑页打开「访问宿主机」。新版只允许执行宿主机指定的任务。任务脚本中固定可执行程序、参数、输入和工作目录。不要在宿主机上执行容器可以改写的代码、构建文件或配置。不要把宿主机的 `~/.ssh` 或任务目录共享给容器。

**旧版迁移**。先停止使用旧连接。在原宿主机账号下运行 `bash tools/hostrun/authorize.sh --revoke`，按提示粘贴旧公钥（通常来自容器 `/config/.ssh/id_host.pub`，自定义别名请用对应的 `.pub`）。工具会备份 `authorized_keys`，只撤销匹配的公钥。关闭已有 SSH 会话。检查旧版写入的 `~/.zshenv`、LaunchAgent、容器中的 SSH 别名及 Claude 全局说明，移除不再使用的配置。请勿粘贴私钥。

1. 在支持 OpenSSH 的宿主机上准备一个仅用于任务的普通账号。容器终端执行 `box-hostrun-setup --host-user 任务账号`，复制输出的公钥。
2. 在宿主机上用该账号进入一份可信、未共享的项目目录，执行 `bash tools/hostrun/authorize.sh`，按提示粘贴公钥。脚本安装受限制的强制命令，打印该密钥对应的任务目录。不要另行追加裸公钥。
3. 只将审核过的可执行脚本放入该目录。例如创建名为 `version` 的脚本，首行为 `#!/bin/sh`，第二行为 `exec /usr/bin/uname -s`，再赋予执行权限。任务名使用字母或数字开头，后续允许字母、数字、连字符、下划线，最多 48 位。
4. 在容器运行 `hostrun --check` 并在首次连接时核对宿主机指纹。用 `hostrun --ls` 查看任务，`hostrun version` 执行。后台任务需要宿主机安装 tmux，使用 `hostrun -d 作业名 任务名`，再用 `--log`、`--wait`、`--attach` 或 `--kill` 加作业名管理。每个作业使用新名字，日志保留在该密钥的 jobs 目录，由宿主机账号清理。

不再传递任意 Shell 命令、自动安装宿主机软件或同步钥匙串、环境和技能。撤销新授权时使用同一工具的 `--revoke` 和 `id_goldcage_tasks.pub`。
