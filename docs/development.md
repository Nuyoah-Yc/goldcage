# 开发说明

## 目录结构

```text
goldcage/
├─ compose.yaml                 容器编排（net 透明代理网关 + desktop 桌面）
├─ compose.dmi.yaml             DMI 硬件信息伪造覆盖层（按需自动启用）
├─ compose.admin.yaml           网页管理后台的编排（数据库、Redis、后端、前端、桌面入口）
├─ entry/                       全部桌面共用的网页入口（nginx），按路径转发到各台桌面
├─ scaffold-system/             管理后台后端（Kotlin、Spring Boot），远程桌面模块在 scaffold-modules
├─ scaffold-vue/                管理后台前端（Vue 3），远程桌面页面在 src/modules/desktop，门户在 src/views/portal
├─ LICENSE                      许可证：PolyForm Noncommercial 1.0.0（禁止商用）
├─ .env.example                 环境变量模板（复制为 .env 使用）
├─ proxy/
│  ├─ sing-box.json.example     sing-box 透明代理配置模板（复制为 sing-box.json）
│  └─ resolv.conf               只读 DNS 配置（配合 tun0 走远端 DoH）
├─ desktop/                     桌面镜像 Dockerfile 与初始化 / 工具脚本
│  └─ keysync/                  GTK 输入法模块源码（防中文丢字，构建镜像时编译）
├─ docs/
│  ├─ index.html                项目主页（可用 GitHub Pages 发布：Settings → Pages → main 分支的 /docs）
│  ├─ assets/                   图标、宣传图和界面截图
│  ├─ remote-desktop-admin.md   网页管理后台的使用、接口、权限与实现说明
│  ├─ scripts.md                用启动脚本部署和管理桌面
│  ├─ usage.md                  桌面里的应用、更新、输入和宿主机任务
│  ├─ architecture.md           技术架构、隔离做法与已知限制
│  ├─ development.md            目录结构与检查命令
│  └─ input-drop.md             中文输入丢字的原因、证据与修复
├─ tools/
│  └─ input-repro/              丢字复现与回归测试工具（在桌面容器里运行）
├─ linux/                       Linux 命令行脚本和 Docker Engine 网络配置
├─ mac/                         macOS 双击脚本（start / stop / update / check / config / rebuild / admin）
├─ windows/                     Windows 双击脚本与 .wslconfig 示例
├─ tests/                       离线检查，命令见下文
└─ .github/workflows/ci.yml     推送和合并请求时自动运行离线检查
```

## 检查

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

构建桌面镜像后，运行 `bash tests/desktop-hardware.sh goldcage-desktop:3` 验证硬件查询。脚本使用临时离线容器，分别检查未配置时的默认行为、普通用户的 Bash 查询、程序直接读取 JSON 和通过环境变量访问硬件快照的结果。

硬件采集器的测试只使用模拟数据。Windows 运行 `powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/hardware/test-collect.ps1`，Linux 运行 `python3 -B tools/hardware/test_collect.py`。

## 固定的版本

管理后台的后端依赖由 Spring Boot 统一管理版本，`scaffold-system/pom.xml` 里另外覆盖了几个有安全更新的库。升级 Spring Boot 后，自带版本不低于覆盖的版本时，删掉对应的覆盖。前端依赖用 `npm audit --registry=https://registry.npmjs.org` 检查已知漏洞，国内镜像源不支持这个命令。

Webtop、sing-box 和 mihomo 已按多架构镜像摘要固定。`--pull` 只拉取指定内容。更新版本时请审核新摘要并同步修改 Dockerfile 或 Compose。管理后台用的 sing-box 和 mihomo 镜像写在「参数配置」和 `DesktopMonitor.kt` 的默认值里。ChatGPT 安装包按版本和 SHA256 固定。其他 apt 软件包和命令行工具的版本仍可能随时间更新。
