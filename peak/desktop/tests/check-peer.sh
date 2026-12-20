#!/bin/bash
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp ../../../android/app/src/main/assets/peak-peer.html "$work/"
swiftc -swift-version 5 -target arm64-apple-macos14.0 ../Peer.swift PeerProbe.swift -o "$work/probe"
"$work/probe" "$work" &
pid=$!
node preview.cjs "$work" || { wait "$pid" || true; exit 1; }
wait "$pid"
