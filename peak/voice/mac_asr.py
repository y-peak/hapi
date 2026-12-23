"""Private Mac worker. SSH forwards only the Unix socket. No audio history."""
import os
import socketserver
import socket
import struct
from pathlib import Path

import numpy as np
from mlx_audio.stt.utils import load

ROOT = Path(__file__).resolve().parent
MODEL = ROOT / 'Qwen3-ASR-1.7B-4bit'
WORDS = (ROOT / 'hotwords.txt').read_text().strip().splitlines()
RATE = 16000
LIMIT = 300 * RATE * 2
SOCK = Path.home() / '.hapi/peak/qwen-asr.sock'


def transcribe(model, pcm):
    audio = np.frombuffer(pcm, dtype='<i2').astype('float32') / 32768
    parts = []
    while len(audio):
        end = len(audio)
        if end > RATE * 28:
            windows = audio[RATE*19:RATE*27].reshape(-1, RATE//10)
            end = RATE*19 + int(np.argmin(np.mean(windows**2, axis=1))) * (RATE//10) + RATE//20
        segment, audio = audio[:end], audio[end:]
        if len(segment) < RATE//8 or np.max(np.abs(segment)) < .002:
            continue
        cap = int(64 + len(segment)/RATE * 11)
        text = model.generate(segment, hotwords=WORDS, max_tokens=cap).text.strip()
        if text:
            parts.append(text)
    return ' '.join(parts)


class Speech(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(20)
        header = self.rfile.read(4)
        if len(header) != 4:
            return
        size, = struct.unpack('!I', header)
        if size > LIMIT or size % 2:
            return
        pcm = self.rfile.read(size)
        if len(pcm) != size:
            return
        result = transcribe(self.server.model, pcm).encode()
        self.wfile.write(struct.pack('!I', len(result)) + result)


class Worker(socketserver.UnixStreamServer):
    def handle_error(self, request, client_address):
        # Exceptions may include audio data. Keep the worker available for retry.
        print('ASR request failed', flush=True)


if __name__ == '__main__':
    os.umask(0o077)
    if SOCK.is_socket():
        with socket.socket(socket.AF_UNIX) as probe:
            try:
                probe.connect(str(SOCK))
            except ConnectionRefusedError:
                SOCK.unlink()
            else:
                raise SystemExit('ASR already running')
    with Worker(str(SOCK), Speech) as worker:
        worker.model = load(str(MODEL))
        worker.serve_forever()
