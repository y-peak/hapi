#!/bin/sh
set -e
umask 077
codex=/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin/codex
export CODEX_HOME="$HOME/.codex"
"$codex" app-server daemon version >/dev/null 2>&1 || "$codex" app-server daemon start
test -S "$HOME/.codex/app-server-control/app-server-control.sock"
/bin/launchctl setenv CODEX_APP_SERVER_USE_LOCAL_DAEMON 1
# Login agents and LaunchServices share this user's GUI environment.
# Use only the local, user-owned daemon. Never override a custom endpoint.
socket="$HOME/.codex/app-server-control/app-server-control.sock"
test -O "$socket"
url="ws+unix://localhost$socket:/rpc"
old=$(/bin/launchctl getenv CODEX_APP_SERVER_WS_URL || true)
if [ -z "$old" ] || [ "$old" = "$url" ]; then
    /bin/launchctl setenv CODEX_APP_SERVER_WS_URL "$url"
fi
