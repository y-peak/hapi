"""Serve the existing authenticated transcription API using only the Mac worker."""
import hmac
import io
import json
import os
import socket
import struct
from email.parser import BytesParser
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import av

SOCK = '/run/peak-qwen.sock'
LIMIT = 300 * 32000


def decode(data):
    pcm = bytearray()
    with av.open(io.BytesIO(data), options={'protocol_whitelist': 'pipe'}) as recording:
        if not set(recording.format.name.split(',')).intersection(['mov','wav','webm','mp3','ogg','flac','aac']):
            raise ValueError()
        resampler = av.AudioResampler(format='s16', layout='mono', rate=16000)
        for frame in recording.decode(audio=0):
            for chunk in resampler.resample(frame):
                pcm.extend(chunk.to_ndarray().tobytes())
            if len(pcm) > LIMIT:
                raise ValueError()
        for chunk in resampler.resample(None):
            pcm.extend(chunk.to_ndarray().tobytes())
    if not 0 < len(pcm) <= LIMIT:
        raise ValueError()
    return pcm


def mac(pcm):
    with socket.socket(socket.AF_UNIX) as conn:
        conn.settimeout(18 if len(pcm) <= 16*32000 else 85)
        conn.connect(SOCK)
        conn.sendall(struct.pack('!I', len(pcm)) + pcm)
        with conn.makefile('rb') as reader:
            header = reader.read(4)
            if len(header) != 4:
                raise ConnectionError()
            size, = struct.unpack('!I', header)
            if size > 100000:
                raise ConnectionError()
            text = reader.read(size)
            if len(text) != size:
                raise ConnectionError()
            return text.decode()


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(15)

    def log_message(self, *args):
        pass

    def reply(self, code, payload):
        body = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if self.path != '/v1/audio/transcriptions' or not hmac.compare_digest(
                self.headers.get('Authorization','').encode(), self.server.auth):
            return self.reply(403, {})
        try:
            length = int(self.headers.get('Content-Length','0'))
            if not 0 < length <= 26*1024*1024:
                return self.reply(413, {})
            ct = self.headers.get('Content-Type', '')
            if not ct.startswith('multipart/form-data;'):
                return self.reply(400, {})
            form = BytesParser().parsebytes(b'Content-Type: '+ct.encode()+b'\r\n\r\n'+self.rfile.read(length))
            data = next(p.get_payload(decode=True) for p in form.walk()
                        if p.get_param('name',header='Content-Disposition') == 'file')
            pcm = decode(data)
        except Exception:
            return self.reply(422, {'error':'Invalid audio'})
        try:
            text = mac(pcm)
        except (OSError, UnicodeError):
            return self.reply(503, {'error':'Mac ASR unavailable'})
        self.reply(200, {'text':text, 'model':'qwen3-asr-1.7b'})


if __name__ == '__main__':
    secret = Path(os.environ['CREDENTIALS_DIRECTORY'], 'token').read_text().strip()
    if not secret:
        raise SystemExit('Missing voice credential')
    with HTTPServer(('127.0.0.1',18752), Handler) as http:
        http.auth = ('Bearer ' + secret).encode()
        http.serve_forever()
