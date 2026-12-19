#!/bin/sh
set -e
umask 077
codex=/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin/codex
export CODEX_HOME="$HOME/.codex"
"$codex" app-server daemon version >/dev/null 2>&1 || "$codex" app-server daemon start
test -S "$HOME/.codex/app-server-control/app-server-control.sock"
/bin/launchctl setenv CODEX_APP_SERVER_USE_LOCAL_DAEMON 1
