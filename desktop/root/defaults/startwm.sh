#!/bin/bash
# 桌面会话入口（由 Selkies 以 `bash /defaults/startwm.sh` 启动）。
# 先清掉只给容器初始化和 Selkies 用的环境变量，再交给底座原来的启动脚本（构建时改名为 startwm.base.sh）。
# 这样桌面里的程序（包括 Claude）看到的是一个普通桌面的环境，而不是容器的配置参数。

for v in $(compgen -e); do
  case "$v" in
    # 会话需要：Selkies 的会话总线和输入转发（LD_PRELOAD）
    SELKIES_SESSION_BUS|SELKIES_SESSION_ID) ;;
    # 容器配置、Selkies 画面参数、底座内部变量：桌面程序用不到
    PASSWORD|CUSTOM_USER|DESKTOP_PASSWORD|SELKIES_*|PIXELFLUX_*|BOX_*|HOST_*|TITLE|LICENSE_KEY|LSIO_*|S6_*|VIRTUAL_ENV|PUID|PGID|START_DOCKER|DISABLE_DRI3|NVIDIA_*|FAKE_UDEV_LIB)
      unset "$v" ;;
  esac
done

# PATH 里去掉底座内部用的目录
clean=""
IFS=: read -r -a parts <<<"$PATH"
for p in "${parts[@]}"; do
  case "$p" in /lsiopy/bin|/command|"") continue ;; esac
  clean="${clean:+$clean:}$p"
done
export PATH="$clean"

# 即使桌面启动器重置了环境，图形程序也能通过固定路径找到后台配置。
if [[ -r /etc/goldcage/hardware.json && -d /run/goldcage-hardware ]]; then
  export GOLDCAGE_HARDWARE_FILE=/etc/goldcage/hardware.json
  export GOLDCAGE_HARDWARE_ROOT=/run/goldcage-hardware
else
  unset GOLDCAGE_HARDWARE_FILE GOLDCAGE_HARDWARE_ROOT
fi

# 注销后 Selkies 会重新运行本脚本。Plasma 靠 systemd 收尾，容器里没有，上一个会话的组件会留下来，
# 变成两套面板和快捷键服务。这里只清 Plasma 自己的组件和它的会话总线，不动 tmux 等用户后台任务。
# 进程名按内核的 15 个字符截断。
pkill -x 'plasmashell|kwin_x11|kded6|ksmserver|kglobalacceld|kaccess|xembedsniproxy|gmenudbusmenupr|kactivitymanage|knighttimed|xsettingsd'
pkill -f '^/usr/bin/dbus-daemon --syslog --fork .*--session$'

exec bash /defaults/startwm.base.sh "$@"
