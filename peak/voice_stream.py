"""Peak streaming speech. Ordered 16 kHz PCM frames, bounded re-decoding, explicit feedback."""
import base64
import hashlib
import io
import json

import os
from pathlib import Path
import re
import shutil
import struct
import threading
import time
import urllib.request
import uuid
import wave

SECOND = 32000
TTL = 1800


def wav(pcm):
    out = io.BytesIO()
    with wave.open(out, 'wb') as file:
        file.setparams((1, 2, 16000, 0, 'NONE', ''))
        file.writeframes(pcm)
    return out.getvalue()


def recognize(auth, pcm):
    if len(pcm) < SECOND // 8:
        return ''
    boundary = uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="provider"\r\n\r\nopenai-compatible\r\n'
            f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="part.wav"\r\n'
            'Content-Type: audio/wav\r\n\r\n').encode() + wav(pcm) + f'\r\n--{boundary}--\r\n'.encode()
    req = urllib.request.Request('http://127.0.0.1:3006/api/voice/transcription', data=body,
        headers={'Authorization': auth, 'Content-Type': 'multipart/form-data; boundary=' + boundary})
    with urllib.request.urlopen(req, timeout=25) as response:
        return json.load(response)['text'].strip()


def split(pcm):
    # Prefer a pause of at least 250 ms, preserve short phrases without splitting words.
    if len(pcm) < 3 * SECOND:
        return 0
    size = SECOND // 20
    runs = 0
    quiet = []
    for pos in range(2 * SECOND, min(len(pcm), 14 * SECOND) - size + 1, size):
        frame = struct.unpack_from('<800h', pcm, pos)
        power = sum(x*x for x in frame) / 800
        quiet.append((power, pos))
        runs = runs + 1 if power < 200**2 else 0
        if runs >= 5:
            return pos - 2 * size
    if len(pcm) >= 14 * SECOND:
        return min(quiet[-80:])[1]
    return 0


def atomic(path, content):
    temp = path.with_suffix('.part')
    temp.write_bytes(content)
    temp.replace(path)


class VoiceStream:
    def __init__(self, root, decode=recognize):
        self.root = Path(root)
        self.decode = decode
        self.locks = [threading.Lock() for _ in range(32)]

    def lock(self, key):
        return self.locks[int(key[:2], 16) % len(self.locks)]

    def clean(self):
        for folder in self.root.glob('*'):
            if not re.fullmatch('[a-f0-9]{32}', folder.name):
                continue
            with self.lock(folder.name):
                if folder.exists() and not (folder/'queued').exists() and time.time()-folder.stat().st_mtime > TTL:
                    shutil.rmtree(folder)

    def sweep(self):
        while True:
            try:
                self.clean()
            except OSError:
                pass
            time.sleep(60)

    def handle(self, data, auth='', mac=False):
        op = data.get('op')
        if mac and op == 'pull':
            for marker in sorted(self.root.glob('*/queued')):
                key = marker.parent.name
                with self.lock(key):
                    if not marker.exists():
                        continue
                    audio = wav((marker.parent/'pcm').read_bytes())
                    return dict(id=key, audio=base64.b64encode(audio).decode(),
                                sha256=hashlib.sha256(audio).hexdigest(), **json.loads(marker.read_text()))
            return {}
        key = data.get('id', '')
        if not re.fullmatch('[a-f0-9]{32}', key):
            raise ValueError()
        folder = self.root/key
        with self.lock(key):
            queued = folder/'queued'
            raw = folder/'pcm'
            state = folder/'state'
            if mac:
                if op != 'ack' or not queued.exists() or data.get('sha256') != hashlib.sha256(wav(raw.read_bytes())).hexdigest():
                    raise ValueError()
                shutil.rmtree(folder)
                return dict(ok=True)
            if op in ('accurate', 'cancel'):
                if folder.is_dir() and not queued.exists():
                    shutil.rmtree(folder)
                return dict(ok=True)
            if op == 'incorrect':
                if not state.exists():
                    return dict(ok=False, expired=True)
                saved = json.loads(state.read_text())
                if not saved['done'] or not saved['text']:
                    raise ValueError()
                if not queued.exists():
                    atomic(queued, json.dumps(dict(text=saved['text'], time=saved['time'])).encode())
                return dict(ok=True)
            if op != 'chunk' or queued.exists():
                raise ValueError()
            offset = data['offset']
            pcm = base64.b64decode(data['audio'], validate=True)
            if type(offset) is not int or type(data.get('final', False)) is not bool:
                raise ValueError()
            end = offset + len(pcm)
            final = data.get('final') is True

            def ack(text):
                return dict(ok=True, nextOffset=end, final=final, **({'text': text} if final else {}))
            if offset < 0 or len(pcm) % 2 or end > SECOND * 300 or len(pcm) > 16 * SECOND:
                raise ValueError()
            if not folder.exists():
                if offset or len(list(self.root.glob('*'))) >= 256:
                    raise ValueError()
                folder.mkdir(parents=True, mode=0o700)
            prev = json.loads(state.read_text()) if state.exists() else dict(end=0, start=0, prefix='', done=False)
            if offset != prev['end'] or prev['done']:
                if end == prev['end'] and prev.get('offset') == offset and prev['done'] == final:
                    # An identical offset and length do not prove an identical frame.
                    with raw.open('rb') as f:
                        f.seek(offset)
                        if f.read(len(pcm)) != pcm:
                            raise ValueError()
                    return ack(prev['text'])
                raise ValueError()
            with open(raw, 'r+b' if raw.exists() else 'wb') as f:
                f.seek(offset)
                f.write(pcm)
                f.truncate()
            start, prefix = prev['start'], prev['prefix']
            with raw.open('rb') as f:
                f.seek(start)
                tail = f.read()
            while (cut := split(tail)):
                prefix = (prefix + ' ' + self.decode(auth, tail[:cut])).strip()
                start += cut
                tail = tail[cut:]
            # Recording clients only display the final text. Keep the unfinished
            # phrase as PCM until a pause, the segment limit or the final chunk.
            text = (prefix + ' ' + self.decode(auth, tail)).strip() if final and tail else prefix
            atomic(state, json.dumps(dict(start=start, prefix=prefix, end=end, offset=offset,
                                          text=text, time=int(time.time()), done=final)).encode())
            return ack(text)
