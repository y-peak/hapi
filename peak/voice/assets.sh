#!/usr/bin/env bash
# Prepare a portable set of model files and Linux x86_64 wheels.
set -euo pipefail
cd "$(dirname "$0")"
target=${1:?absolute bundle directory required}
[[ "$target" = /* ]]
mkdir -p "$target/wheels"
source_url="${HF_ENDPOINT:-https://huggingface.co}/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07"
while read -r hash file; do
    if [[ ! -f "$target/$file" ]]; then
        curl --proto '=https' -fsSL --retry 3 --max-time 900 "$source_url/$file" -o "$target/$file.part"
        echo "$hash  $target/$file.part" | sha256sum --check
        mv "$target/$file.part" "$target/$file"
    fi
done < models.sha256
(cd "$target" && sha256sum --check -) < models.sha256
python3 -m pip download --disable-pip-version-check --only-binary=:all: --require-hashes \
    -r requirements.txt -d "$target/wheels"
