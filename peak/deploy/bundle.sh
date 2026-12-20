#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bundle=${1:?absolute output directory required}
bash ../voice/assets.sh "$bundle"
if [[ ! -f "$bundle/hapi" ]]; then
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    curl --proto '=https' -fsSL --retry 3 --max-time 900 \
        https://github.com/tiann/hapi/releases/download/v0.37.3/hapi-linux-x64-baseline.tar.gz -o "$tmp/hapi.tgz"
    echo "8cb541c965dea7217e7b099def2f8a4f6b1567524960224555cad07af1dd591f  $tmp/hapi.tgz" | sha256sum -c -
    tar -xzf "$tmp/hapi.tgz" -C "$tmp"
    install -m 755 "$tmp/hapi" "$bundle/hapi"
fi
bash verify.sh "$bundle"
