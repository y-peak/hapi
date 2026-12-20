import io, json, os, re, hmac
from email.parser import BytesParser
from http.server import HTTPServer, BaseHTTPRequestHandler
from pathlib import Path
import av
import numpy as np
import sherpa_onnx

secret = Path(os.environ['CREDENTIALS_DIRECTORY'], 'token').read_text().strip()
recognizer = sherpa_onnx.OfflineRecognizer.from_sense_voice(
    model='model.onnx', tokens='tokens.txt', num_threads=2,
    use_itn=True, language='auto', provider='cpu')
rate = 16000

def recognize(audio):
    pcm = bytearray()
    with av.open(io.BytesIO(audio), options={'protocol_whitelist': 'pipe'}) as recording:
        if not set(recording.format.name.split(',')).intersection(['mov','wav','webm','mp3','ogg','flac','aac']):
            raise ValueError()
        resampler = av.AudioResampler(format='s16', layout='mono', rate=rate)
        for frame in recording.decode(audio=0):
            for chunk in resampler.resample(frame):
                pcm.extend(chunk.to_ndarray().tobytes())
            if len(pcm) > 2 * rate * 300:
                raise ValueError()
        for chunk in resampler.resample(None):
            pcm.extend(chunk.to_ndarray().tobytes())
    samples = np.frombuffer(pcm, dtype=np.int16).astype('float32') / 32768
    texts = []
    while len(samples):
        end = len(samples)
        if end > rate * 28:
            # Cut longer recordings at a quiet 100 ms window.
            window = samples[rate*19:rate*27].reshape(-1, rate//10)
            end = rate*19 + int(np.argmin(np.mean(window**2, axis=1))) * (rate//10) + rate//20
        part, samples = samples[:end], samples[end:]
        if len(part) < rate//8 or np.max(np.abs(part)) < 0.002:
            continue
        stream = recognizer.create_stream()
        stream.accept_waveform(rate, part)
        recognizer.decode_stream(stream)
        texts.append(re.sub(r'<\|[^|]+\|>', '', stream.result.text).strip())
    return ' '.join(texts).strip()

class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(15)
    def log_message(self, *args):
        pass
    def reply(self, code, payload):
        data=json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_POST(self):
        if self.path != '/v1/audio/transcriptions' or not hmac.compare_digest(
                self.headers.get('Authorization','').encode(), ('Bearer '+secret).encode()):
            return self.reply(403,{})
        try:
            length=int(self.headers.get('Content-Length', '0'))
            if not 0 < length <= 26*1024*1024:
                return self.reply(413,{})
            content_type=self.headers['Content-Type']
            if not content_type.startswith('multipart/form-data;'):
                return self.reply(400,{})
            form=BytesParser().parsebytes(b'Content-Type: '+content_type.encode()+b'\r\n\r\n'+self.rfile.read(length))
            data=next(p.get_payload(decode=True) for p in form.walk()
                      if p.get_param('name',header='Content-Disposition')=='file')
            text=recognize(data)
        except Exception:
            return self.reply(422, {'error':'Invalid audio'})
        self.reply(200,{'text':text})

HTTPServer(('127.0.0.1',18752),Handler).serve_forever()
