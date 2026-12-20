#!/bin/bash
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp ../../../android/app/src/main/assets/peak-peer.html "$work/"
rtc=$(bash ../webrtc.sh)
swiftc -swift-version 5 -target arm64-apple-macos14.0 -F "$rtc" -Xlinker -rpath -Xlinker "$rtc" ../Peer.swift ../RelayEncoder.swift PeerProbe.swift -o "$work/probe"
"$work/probe" "$work" &
pid=$!
node preview.cjs "$work" || { kill "$pid" 2>/dev/null || true; exit 1; }
wait "$pid"
