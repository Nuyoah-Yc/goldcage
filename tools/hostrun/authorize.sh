#!/bin/bash
# 在宿主机的专用非管理员账号下运行，不能从桌面容器或共享目录自动下发脚本。
set -euo pipefail
umask 077
cd "$(dirname "$0")"
action=authorize
case "${1:-}" in
  --revoke) action=revoke ;;
  '') ;;
  *) echo '用法：bash tools/hostrun/authorize.sh [--revoke]' >&2; exit 2 ;;
esac
[ "$#" -le 1 ] && [ "$(id -u)" != 0 ] || { echo '请使用非 root 账号。' >&2; exit 2; }
base="$HOME/.ssh"
file="$base/authorized_keys"
if [ -L "$base" ] || [ -L "$file" ] || [ -L "$base/goldcage" ]; then
  echo '不自动修改包含符号链接的 SSH 配置。' >&2
  exit 1
fi
printf '请粘贴一行 SSH Ed25519 公钥并按回车：' >&2
read -r kind key comment
[[ "$kind" = ssh-ed25519 && "$key" =~ ^[A-Za-z0-9+/]+={0,2}$ ]] || { echo '公钥格式错误。' >&2; exit 2; }
fingerprint=$(printf '%s %s\n' "$kind" "$key" | ssh-keygen -l -E sha256 -f - | awk '{print $2}')
id=$(printf '%s' "${fingerprint#SHA256:}" | tr '+/' '-_')
[[ "$id" =~ ^[A-Za-z0-9_-]{43}$ ]] || exit 2
dir="$base/goldcage/$id"
entry="restrict,command=\"exec /bin/bash ~/.ssh/goldcage/$id/dispatch.sh\" $kind $key goldcage-tasks"
mkdir -p "$base"
chmod 700 "$base"
lock="$base/.goldcage-authorize.lock"
mkdir "$lock" || { echo '另一授权操作正在进行，请稍后再试。' >&2; exit 1; }
trap 'rm -f "$lock/before" "$lock/after"; rmdir "$lock"' EXIT
if [ -f "$file" ]; then cp "$file" "$lock/before"; else : > "$lock/before"; fi
awk -v k="$key" '{for(i=2;i<=NF;i++) if($i==k && $(i-1)=="ssh-ed25519") next; print}' "$lock/before" > "$lock/after"
if [ "$action" = revoke ]; then
  if ! grep -Fq -- "$key" "$lock/before"; then echo "未找到该公钥。"; exit 1; fi
  if [ "$(awk 'END {print NR}' "$lock/before")" = "$(awk 'END {print NR}' "$lock/after")" ]; then
    echo '没有匹配的授权条目。' >&2; exit 1
  fi
else
  if grep -Fq -- "$key" "$lock/before" && ! grep -Fxq -- "$entry" "$lock/before"; then
    echo '发现旧授权。请先核对并使用 --revoke 撤销该公钥。' >&2
    exit 1
  fi
  for p in "$dir" "$dir/tasks" "$dir/dispatch.sh"; do [ ! -L "$p" ] || exit 1; done
  mkdir -p "$dir/tasks"
  chmod 700 "$base/goldcage" "$dir" "$dir/tasks"
  install -m 700 dispatch.sh "$dir/dispatch.sh"
  printf '%s\n' "$entry" >> "$lock/after"
fi
if [ -f "$file" ]; then
  cmp -s "$lock/before" "$file" || { echo 'SSH 配置已变化，请重试。' >&2; exit 1; }
  backup="$(mktemp "$base/authorized_keys.before-goldcage.XXXXXXXX")"
  cat "$file" > "$backup"
  echo "已备份原配置到 $backup"
fi
chmod 600 "$lock/after"
mv "$lock/after" "$file"
if [ "$action" = revoke ]; then
  echo "已撤销公钥 $fingerprint。已建立的 SSH 会话需要另行关闭。"
else
  echo "已安装受限授权 $fingerprint。任务目录为 $dir/tasks"
  echo '仅在这个目录放置你已审核的可执行脚本。不要将此目录映射到容器。'
fi
