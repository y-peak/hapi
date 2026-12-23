"""Reconnect reverse Unix forwarding without touching any live listener."""
import os
from pathlib import Path
import subprocess
import sys

REMOTE = '/run/peak-qwen.sock'
PREPARE = """
import os, socket, stat
path = '/run/peak-qwen.sock'
if os.path.lexists(path):
    before = os.lstat(path)
    if not stat.S_ISSOCK(before.st_mode) or before.st_uid != 0:
        raise SystemExit(1)
    with socket.socket(socket.AF_UNIX) as probe:
        probe.settimeout(2)
        try:
            probe.connect(path)
        except ConnectionRefusedError:
            if os.path.samestat(before, os.lstat(path)):
                os.unlink(path)
        else:
            raise SystemExit(1)
"""
# The listener is owned by sshd. A service restart can change the dynamic group.
GRANT = """
set -e
file=/run/peak-qwen.sock
inode=$(stat -c %i "$file")
parent=$PPID
while kill -0 "$parent" 2>/dev/null && [ "$(stat -c %i "$file")" = "$inode" ]; do
    chgrp peak-voice "$file" && chmod 660 "$file"
    sleep 5
done
"""

if __name__ == '__main__':
    host, key = sys.argv[1:]
    if host.startswith('-'):
        raise SystemExit(1)
    ssh = ['/usr/bin/ssh', '-T', '-C', '-F', '/dev/null', '-oBatchMode=yes',
           '-oStrictHostKeyChecking=yes', '-oIdentitiesOnly=yes', '-oExitOnForwardFailure=yes',
           '-oServerAliveInterval=10', '-oServerAliveCountMax=2', '-oConnectTimeout=8', '-i', key]
    local = Path.home() / '.hapi/peak/qwen-asr.sock'
    subprocess.run(ssh + [host, 'python3 -B -'], input=PREPARE.encode(), check=True, timeout=20)
    os.execv(ssh[0], ssh + ['-R', f'{REMOTE}:{local}', host, GRANT])
