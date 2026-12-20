#!/bin/bash
set -eu
cd "$(dirname "$0")"
app="${1:-$HOME/Applications/Peak Desktop.app}"
mkdir -p "$app/Contents/MacOS"
swiftc -swift-version 5 -target arm64-apple-macos14.0 -O PeakDesktop.swift Peer.swift Media.swift Labels.swift Panel.swift -o "$app/Contents/MacOS/PeakDesktop"
cat > "$app/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>io.github.ypeak.remote.desktop</string>
<key>CFBundleExecutable</key><string>PeakDesktop</string>
<key>CFBundleName</key><string>Peak Desktop</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>3</string>
<key>CFBundleShortVersionString</key><string>1.2</string>
<key>LSMinimumSystemVersion</key><string>14.0</string>
<key>NSLocalNetworkUsageDescription</key><string>在局域网内向已配对的手机直接传输共享画面。</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
PLIST
mkdir -p "$app/Contents/Resources"
cp ../../android/app/src/main/assets/peak-peer.html "$app/Contents/Resources/"
codesign --force --sign - "$app"
codesign --verify --strict "$app"
