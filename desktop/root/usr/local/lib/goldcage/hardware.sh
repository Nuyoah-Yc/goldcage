# 仅对配置了硬件的交互式 Bash 启用。程序、脚本和绝对路径调用仍使用系统工具。
if [[ $- == *i* && -d /run/goldcage-hardware ]]; then
  alias lscpu='/usr/local/bin/box-hardware lscpu'
  alias lsblk='/usr/local/bin/box-hardware lsblk'
  alias dmidecode='/usr/local/bin/box-hardware dmidecode'
fi
