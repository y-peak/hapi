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
# Include the private late-result guard with the pinned bridge sources.
cp cli/src/codex/shared/attachedHistory.ts "$tmp/cli/src/codex/shared/attachedHistory.ts"
patch -s -d "$tmp" -p1 < peak/bridge-current-turn.patch
cp cli/src/codex/shared/projection.ts "$tmp/cli/src/codex/shared/projection.ts"
cp cli/src/codex/shared/settings.ts "$tmp/cli/src/codex/shared/settings.ts"
patch -s -d "$tmp" -p1 < peak/bridge-settings.patch
# Ownership checks and the callers that identify fresh allocations are a unit.
cp cli/src/codex/shared/{registry,runtime}.ts "$tmp/cli/src/codex/shared/"
# Exercise the assembled tree, including the same regressions as the private checkout.
for suite in attachedHistory projection registry root settings; do
    cp "cli/src/codex/shared/$suite.test.ts" "$tmp/cli/src/codex/shared/"
done
revision=$(git rev-parse HEAD)
cd "$tmp"
bun install --frozen-lockfile --ignore-scripts --filter ./cli
cd cli
bun run vitest run src/codex/shared/{attachedHistory,projection,registry,root,settings}.test.ts
bun run scripts/build-executable.ts --outdir "$out"
binary="$out/bun-darwin-arm64/hapi"
"$binary" --version
codesign -v "$binary"
{
    printf 'base=%s\ncheckout=%s\n' "$base" "$revision"
    shasum -a 256 src/codex/shared/{attachedHistory,projection,registry,root,runtime,settings}.ts
    (cd "$out" && shasum -a 256 bun-darwin-arm64/hapi)
} >"$out/bridge-manifest.txt"
