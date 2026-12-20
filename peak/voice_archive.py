"""Pull explicitly marked samples. The original recording remains queued until verified."""
import base64
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import urllib.request


def archive(sample, root):
    key = sample['id']
    if not re.fullmatch('[a-f0-9]{32}', key):
        raise ValueError()
    audio = base64.b64decode(sample['audio'], validate=True)
    if hashlib.sha256(audio).hexdigest() != sample['sha256']:
        raise ValueError()
    stamp = datetime.datetime.fromtimestamp(sample['time'], datetime.timezone(datetime.timedelta(hours=8)))
    day = root / stamp.strftime('%Y-%m-%d')
    day.mkdir(parents=True, exist_ok=True, mode=0o700)
    dest = day / (stamp.strftime('%H%M%S-') + key)
    if not dest.exists():
        temp = Path(tempfile.mkdtemp(dir=day, prefix='.writing-'))
        try:
            (temp/'original.wav').write_bytes(audio)
            (temp/'transcript.txt').write_text(sample['text'], encoding='utf8')
            (temp/'correction.txt').write_text('', encoding='utf8')
            temp.rename(dest)
        finally:
            if temp.exists():
                shutil.rmtree(temp)
    if (dest/'original.wav').read_bytes() != audio or (dest/'transcript.txt').read_text(encoding='utf8') != sample['text']:
        raise ValueError()
    return dict(op='ack', id=key, sha256=sample['sha256'])


def sync():
    os.umask(0o077)
    home = Path.home()/'.hapi'
    base = json.loads((home/'settings.json').read_text())['apiUrl'].rstrip('/')
    if not base.startswith('https://'):
        raise ValueError()
    root = Path(os.environ.get('PEAK_VOICE_ARCHIVE', str(Path.home()/'Peak-Voice')))
    if not root.is_dir():
        return
    token = (home/'peak/worker.key').read_text().strip()

    def post(body):
        req = urllib.request.Request(base + '/api/peak/voice/mac', data=json.dumps(body).encode(),
            headers={'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'})
        with urllib.request.urlopen(req, timeout=120) as response:
            return json.load(response)

    for _ in range(10):
        sample = post(dict(op='pull'))
        if not sample:
            return
        post(archive(sample, root))


if __name__ == '__main__':
    status = Path.home()/'.hapi/peak/voice-archive.status'
    try:
        sync()
        status.write_text("ok")
    except Exception as exc:
        status.write_text(type(exc).__name__ + " " + str(getattr(exc, "errno", None)))
        raise SystemExit(1)
