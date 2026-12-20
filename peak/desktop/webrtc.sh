#!/bin/bash
# Verified macOS prebuilt. No download occurs after the pinned archive has been cached.
set -eu
cache="${PEAK_RTC_CACHE:-$HOME/Library/Caches/PeakRemote/WebRTC-159.0.0}"
mkdir -p "$cache"
archive="$cache/mac.zip"
hash=34c3be7fbb40818e1f56215d58998811771692c8324d4583a1237ecc6fbaffa7
if [ ! -e "$archive" ]; then
    curl --fail --location --retry 2 --proto '=https' --proto-redir '=https' \
        https://github.com/stasel/WebRTC/releases/download/159.0.0/WebRTC-M159.xcframework.zip -o "$archive.tmp"
    echo "$hash  $archive.tmp" | shasum -a 256 -c - >&2
    mv "$archive.tmp" "$archive"
fi
echo "$hash  $archive" | shasum -a 256 -c - >&2
if [ ! -d "$cache/expanded" ]; then
    temp=$(mktemp -d "$cache/work.XXXXXXXX")
    ditto -xk "$archive" "$temp"
    mv "$temp" "$cache/expanded"
fi
printf '%s\n' "$cache/expanded/WebRTC.xcframework/macos-x86_64_arm64"
