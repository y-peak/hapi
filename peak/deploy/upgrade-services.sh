#!/usr/bin/env bash
# Apply the split relay to an existing Peak deployment, preserving unrelated site routes.
set -euo pipefail
cd "$(dirname "$0")"
routes=${1:?absolute path to the existing nginx snippet}
[[ $EUID == 0 && $routes = /* && -f $routes && ! -L $routes ]]
app=/opt/peak-hapi
unit=/etc/systemd/system/peak-desktop.service
files=(server.py voice_stream.py preview.py remote.py balance.py)
systemctl is-active --quiet peak-index
if ! systemctl is-active --quiet peak-desktop; then
    [[ -z $(ss -H -lnt "sport = :3017") ]] || exit 1
fi
save=$(mktemp -d /var/backups/peak-services.XXXXXXXX)
echo "Backup $save"
cp -p "$routes" "$save/site.conf"
for name in "${files[@]}"; do cp -p "$app/$name" "$save/"; done
if [[ -f $unit ]]; then cp -p "$unit" "$save/"; fi
python3 - "$routes" "$save/new.conf" <<'PY'
import pathlib,sys
site = pathlib.Path(sys.argv[1]).read_text()
template = pathlib.Path("peak-routes.conf").read_text()
base = "location ^~ /api/peak/ {"
desktop = "location ^~ /api/peak/desktop {"
assert site.count(base) == 1 and site.count(desktop) <= 1
block = template[template.index(desktop):template.index(base)]
if desktop not in site:
    site = site.replace(base, block + base)
elif block not in site:
    raise SystemExit("Existing desktop route differs. Review before replacing.")
pathlib.Path(sys.argv[2]).write_text(site)
PY
rollback() {
    set +e
    for name in "${files[@]}"; do cp -p "$save/$name" "$app/"; done
    cp -p "$save/site.conf" "$routes"
    if [[ -f $save/peak-desktop.service ]]; then
        cp -p "$save/peak-desktop.service" "$unit"
        systemctl daemon-reload
        systemctl restart peak-desktop
    else
        systemctl disable --now peak-desktop
        mv "$unit" "$save/failed.service"
        systemctl daemon-reload
    fi
    systemctl restart peak-index
    nginx -t && systemctl reload nginx
}
trap rollback ERR
for name in "${files[@]}"; do
    install -m 644 "../$name" "$app/$name.new"
    mv "$app/$name.new" "$app/$name"
done
install -m 644 peak-desktop.service "$unit"
cat "$save/new.conf" >"$routes"
nginx -t
systemctl daemon-reload
systemctl enable peak-desktop
systemctl restart peak-desktop
probe() {
    local code
    for _ in {1..15}; do
        code=$(curl --max-time 2 -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$1/api/peak/$2" || true)
        if [[ $code == 401 ]]; then return 0; fi
        sleep 1
    done
    return 1
}
probe 3017 desktop
systemctl reload nginx
systemctl restart peak-index
probe 3016 status
systemctl is-active peak-index peak-desktop
trap - ERR
