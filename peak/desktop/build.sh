#!/bin/bash
set -eu
cd "$(dirname "$0")"
app="${1:-$HOME/Applications/Peak Desktop.app}"
rtc=$(bash webrtc.sh)
identity="${PEAK_CODESIGN_IDENTITY:--}"
if [ "$identity" = "-" ]; then
    echo "Using ad hoc signing. macOS may ask for screen recording access again after a rebuild." >&2
fi
mkdir -p "$app/Contents/MacOS" "$app/Contents/Frameworks" "$app/Contents/Resources"
ditto "$rtc/WebRTC.framework" "$app/Contents/Frameworks/WebRTC.framework"
codesign --force --sign "$identity" "$app/Contents/Frameworks/WebRTC.framework"
cp "$rtc/../LICENSE" "$app/Contents/Resources/WebRTC-LICENSE.txt"
swiftc -swift-version 5 -target arm64-apple-macos14.0 -O -F "$rtc" -Xlinker -rpath -Xlinker @executable_path/../Frameworks PeakDesktop.swift Peer.swift Media.swift ScreenVideo.swift RelayEncoder.swift Panel.swift -o "$app/Contents/MacOS/PeakDesktop"
cat > "$app/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>io.github.ypeak.remote.desktop</string>
<key>CFBundleExecutable</key><string>PeakDesktop</string>
<key>CFBundleName</key><string>Peak Desktop</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>8</string>
<key>CFBundleShortVersionString</key><string>1.6.0</string>
<key>LSMinimumSystemVersion</key><string>14.0</string>
<key>NSLocalNetworkUsageDescription</key><string>在局域网内向已配对的手机直接传输共享画面。</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
PLIST
codesign --force --sign "$identity" "$app"
codesign --verify --deep --strict "$app"
