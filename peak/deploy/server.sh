#!/usr/bin/env bash
# Fresh host only. All input packages are verified before services start.
set -euo pipefail
cd "$(dirname "$0")"
url=${1:?HTTPS Hub origin required}
bundle=${2:?absolute path to Linux bundle required}
[[ $EUID == 0 && $bundle = /* && $url =~ ^https://[a-zA-Z0-9.-]+(:[0-9]+)?$ ]]
for path in /opt/peak-{hapi,voice} /var/lib/peak-{hapi,index} /etc/peak-hapi.env \
    /etc/systemd/system/peak-{hapi,index,desktop,voice}.service; do
    if [[ -e $path ]]; then echo "Existing installation: $path" >&2; exit 1; fi
done
for port in 3006 3016 3017 18752; do
    [[ -z $(ss -H -lnt "sport = :$port") ]] || exit 1
done
bash verify.sh "$bundle"
id peak-hapi >/dev/null 2>&1 || useradd --system --home-dir /var/lib/peak-hapi --shell /usr/sbin/nologin peak-hapi
install -d -m 755 /opt/peak-hapi/releases
install -d -m 700 -o peak-hapi -g peak-hapi /var/lib/peak-{hapi,index}
install -m 755 "$bundle/hapi" /opt/peak-hapi/hapi
install -m 644 ../server.py ../preview.py ../balance.py ../voice_stream.py ../remote.py /opt/peak-hapi/
install -m 644 peak-{hapi,index,desktop}.service peak-balance.socket peak-balance@.service /etc/systemd/system/
printf 'HAPI_PUBLIC_URL=%s\n' "$url" >/etc/peak-hapi.env
runuser -u peak-hapi -- python3 - <<'PY'
import os, secrets
os.umask(0o077)
with open('/var/lib/peak-index/worker.key', 'x') as file:
    file.write(secrets.token_hex(32))
PY
systemctl daemon-reload
systemctl enable --now peak-hapi peak-index peak-desktop peak-balance.socket
curl -fsS --retry 15 --retry-delay 1 --retry-connrefused http://127.0.0.1:3006/health >/dev/null
bash ../voice/install.sh "$bundle"
echo 'Local services ready. Configure HTTPS, pair Mac and phone, then verify /api/peak/status.'
