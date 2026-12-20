#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
bundle=${1:?absolute path required}
[[ $bundle = /* && $(uname -m) = x86_64 ]]
python3 -c 'import sys; assert sys.version_info[:2] == (3, 12)'
echo "0b303a023d18b5b6f214e137873100681d40e60b5b41b75a2fc0f00a0837349d  $bundle/hapi" | sha256sum -c -
(cd "$bundle" && sha256sum -c -) < ../voice/models.sha256
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 -m venv "$tmp/env"
"$tmp/env/bin/pip" install --no-index --find-links="$bundle/wheels" --require-hashes \
    --only-binary=:all: -r ../voice/requirements.txt
"$tmp/env/bin/pip" check
"$tmp/env/bin/python" -c 'import av, numpy, sherpa_onnx'
