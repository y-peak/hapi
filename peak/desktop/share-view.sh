#!/bin/bash
# One foreground, view-only session. No secrets or persistent startup preference.
set -eu
app="${PEAK_DESKTOP_APP:-$HOME/Applications/Peak Desktop.app}"
minutes=${1:-240}
if [ "$#" -gt 1 ] || [[ ! "$minutes" =~ ^[1-9][0-9]{0,2}$ ]] || [ "$minutes" -gt 720 ]; then
    echo 'Usage: share-view.sh [1..720 minutes]' >&2
    exit 2
fi
if pgrep -x PeakDesktop >/dev/null; then
    echo 'Peak Desktop is already open. Stop any existing share and quit before launching a timed view.' >&2
    exit 3
fi
codesign --verify --deep --strict "$app"
test "$(plutil -extract CFBundleIdentifier raw "$app/Contents/Info.plist")" = io.github.ypeak.remote.desktop
test "$(plutil -extract CFBundleVersion raw "$app/Contents/Info.plist")" -ge 6
now=$(date +%s)
until_epoch=$((now + minutes * 60))
log=$(mktemp "${TMPDIR:-/tmp}/peak-view.XXXXXXXX")
trap 'rm -f "$log"' EXIT
open --stdout "$log" "$app" --args --view-once "$now" "$until_epoch"
for _ in {1..40}; do
    state=$(awk '/^peak-view / { last=$2 } END { print last }' "$log")
    case "$state" in
        online) echo "View-only until $(date -r "$until_epoch" '+%Y-%m-%d %H:%M:%S %Z')"; exit 0 ;;
        locked|screen-permission-required|pairing-required|invalid-request|expired-or-locked|stopped)
            echo "Share not confirmed: $state" >&2
            exit 1 ;;
    esac
    sleep 0.5
done
echo 'Share not confirmed. Check Peak Desktop and the Hub.' >&2
exit 1
