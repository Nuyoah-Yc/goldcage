#!/bin/bash
# 更新 Claude、ChatGPT、Antigravity、各套 CLI 和浏览器。更新后重新打开应用即可。
cd "$(dirname "$0")/.." || exit 1
# shellcheck source=lib-instance.sh
. mac/lib-instance.sh
instance_pick "${1:-}"
instance_use "$PICKED" || fail "没有这个实例：$PICKED"
dc exec -u root desktop /usr/local/bin/box-update || fail "实例 $INSTANCE 更新失败，请检查上面的错误"
echo "按回车关闭"; read -r
