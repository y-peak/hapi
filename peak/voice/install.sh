#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[[ $EUID == 0 && $(uname -m) == x86_64 ]]
python3 -c 'import sys; assert sys.version_info[:2] == (3, 12)'
dir=/opt/peak-voice
if [[ $# == 0 ]]; then
    bundle=/var/cache/peak-voice
    bash assets.sh "$bundle"
else
    bundle=$1
    [[ "$bundle" = /* ]]
fi
(cd "$bundle" && sha256sum --check -) < models.sha256
install -d -m 755 "$dir"
umask 022
python3 -m venv "$dir/env"
"$dir/env/bin/pip" install --disable-pip-version-check --no-index --find-links="$bundle/wheels" \
    --only-binary=:all: --require-hashes -r requirements.txt
"$dir/env/bin/pip" check
for name in model.int8.onnx tokens.txt; do
    dest="$dir/${name/.int8/}"
    if ! cmp -s "$bundle/$name" "$dest"; then
        install -m 644 "$bundle/$name" "$dest.new"
        mv "$dest.new" "$dest"
    fi
done
if [[ ! -e $dir/token ]]; then
    (umask 077; set -C; python3 -c 'import secrets; print(secrets.token_hex(32))' > "$dir/token")
fi
grep -Eq '^[0-9a-f]{64}$' "$dir/token"
chmod 600 "$dir/token"
install -m 644 voice.py "$dir/voice.py"
install -m 644 peak-voice.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable peak-voice
systemctl restart peak-voice
python3 connect.py bind
