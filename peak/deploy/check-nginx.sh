#!/usr/bin/env bash
# Template check only. Never let nginx -t initialize the live prefix or temp paths.
set -euo pipefail
if [[ $EUID == 0 ]]; then
    echo 'Run this template check as an unprivileged user.' >&2
    exit 1
fi
cd "$(dirname "$0")"
tmp=$(mktemp -d /tmp/peak-nginx.XXXXXXXX)
trap 'rm -rf "$tmp"' EXIT
cp peak-{map,routes}.conf "$tmp/"
cat >"$tmp/nginx.conf" <<CONF
pid $tmp/nginx.pid;
error_log stderr;
events {}
http {
    access_log off;
    client_body_temp_path $tmp/body;
    proxy_temp_path $tmp/proxy;
    fastcgi_temp_path $tmp/fastcgi;
    uwsgi_temp_path $tmp/uwsgi;
    scgi_temp_path $tmp/scgi;
    include $tmp/peak-map.conf;
    server {
        listen 127.0.0.1:18999;
        include $tmp/peak-routes.conf;
    }
}
CONF
/usr/sbin/nginx -t -e stderr -p "$tmp/" -c "$tmp/nginx.conf"
