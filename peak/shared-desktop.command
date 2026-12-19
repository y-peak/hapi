#!/bin/zsh
set -eu
umask 077
if pgrep -x ChatGPT >/dev/null; then
    echo "ChatGPT 已在运行。请先保存工作并用 ⌘Q 完全退出，再双击此文件。"
    exit 1
fi
/bin/sh "$HOME/.hapi/peak/start.sh" >/dev/null
# Explicit localhost keeps desktop routing local. ws uses only the Unix socket path.
export CODEX_APP_SERVER_WS_URL="ws+unix://localhost$HOME/.codex/app-server-control/app-server-control.sock:/rpc"
[[ -S "$HOME/.codex/app-server-control/app-server-control.sock" ]] || exit 1
echo "正在连接 Mac 本机共享服务…"
/usr/bin/nohup /Applications/ChatGPT.app/Contents/MacOS/ChatGPT </dev/null >/dev/null 2>&1 &
pid=$!
echo "$pid" > "$HOME/.hapi/peak/shared-desktop.pid"
for i in {1..45}; do
    sleep 1
    kill -0 "$pid" 2>/dev/null || break
    logs=("$HOME/Library/Logs/com.openai.codex"/**/*-"$pid"-t0-*.log(N))
    (( ${#logs} )) || continue
    run=${logs[-1]%-$pid-t0-*}
    files=("$run"-*.log(N))
    if grep -qh 'hostId=local transport=websocket' "${files[@]}" &&
       grep -qh 'hostId=local initialized=true .*next=connected .*transport=websocket' "${files[@]}"; then
        echo "共享连接已就绪。请打开目标会话，然后在手机点恢复。"
        exit 0
    fi
done
echo "未确认共享连接，请暂时别点恢复。"
exit 1
