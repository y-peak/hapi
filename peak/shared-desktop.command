#!/bin/zsh
set -eu
umask 077
if pgrep -x ChatGPT >/dev/null; then
    echo "请先保存工作并用 ⌘Q 退出 ChatGPT，再双击此文件。"
    exit 1
fi
/bin/sh "$HOME/.hapi/peak/start.sh"
export CODEX_APP_SERVER_WS_URL="ws+unix://$HOME/.codex/app-server-control/app-server-control.sock:/rpc"
echo $$ > "$HOME/.hapi/peak/shared-desktop.pid"
exec /Applications/ChatGPT.app/Contents/MacOS/ChatGPT
