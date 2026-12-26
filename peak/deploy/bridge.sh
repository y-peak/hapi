#!/usr/bin/env bash
# Build into a separate directory without touching running sessions.
set -euo pipefail
cd "$(dirname "$0")/../.."
out=${1:?absolute output directory required}
[[ $out = /* && $(uname -sm) = 'Darwin arm64' && $(bun --version) = 1.4.4 ]]
base=12f090e00f937ff0e7860ad85b97273e20645bae
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive "$base" | tar -xf - -C "$tmp"
patch -s -d "$tmp" -p1 < peak/bridge-timeouts.patch
git diff e5fd2042^ e5fd2042 -- cli/src/codex/shared | patch -s -d "$tmp" -p1
# The private sources are the single implementation. Adapt only the native-id
# metadata helper missing from the pinned 0.37.3 protocol.
cp cli/src/codex/shared/{attached,attachedHistory,delivery,historyWindow,projection,queue,registry,root,runtime,settings}.ts "$tmp/cli/src/codex/shared/"
patch -s -d "$tmp" -p1 < peak/bridge-compat.patch
cp cli/src/codex/utils/appServerEventConverter{,.test}.ts "$tmp/cli/src/codex/utils/"
cp cli/src/ui/{logger,bridgeLog,bridgeLog.test}.ts "$tmp/cli/src/ui/"
for suite in attachedHistory projection queue registry root settings; do
    cp "cli/src/codex/shared/$suite.test.ts" "$tmp/cli/src/codex/shared/"
done
revision=$(git rev-parse HEAD)
cd "$tmp"
bun install --frozen-lockfile --ignore-scripts --filter ./cli
cd cli
bun run typecheck
bun run vitest run src/codex/shared src/codex/utils/appServerEventConverter.test.ts src/ui/bridgeLog.test.ts
bun run scripts/build-executable.ts --outdir "$out"
binary="$out/bun-darwin-arm64/hapi"
"$binary" --version
codesign -v "$binary"
{
    printf 'base=%s\ncheckout=%s\n' "$base" "$revision"
    shasum -a 256 src/codex/shared/{attached,attachedHistory,delivery,historyWindow,projection,queue,registry,root,runtime,settings}.ts \
        src/codex/utils/appServerEventConverter.ts src/ui/{bridgeLog,logger}.ts
    (cd "$out" && shasum -a 256 bun-darwin-arm64/hapi)
} >"$out/bridge-manifest.txt"
