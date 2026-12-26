import base64
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from voice_stream import VoiceStream, SECOND, wav
from voice_archive import archive


class StreamTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.stream = VoiceStream(self.root/'server', lambda auth, pcm: 'skill' if pcm else '')
        self.key = 'a'*32

    def send(self, op, **kwargs):
        return self.stream.handle(dict(id=self.key, op=op, **kwargs))

    def test_decode_each_sample_once_including_empty_final(self):
        for interval in (0, 4, 6):
            decoded = []
            self.stream.decode = lambda _, pcm: decoded.append(pcm) or "skill"
            pcm = b""
            for t in range(2, 61, 2):
                pause = SECOND // 2 if interval and t % interval == 0 else 0
                chunk = bytes([0, 2]) * (SECOND - pause//2) + bytes(pause)
                payload = dict(offset=len(pcm), audio=base64.b64encode(chunk).decode())
                self.send("chunk", **payload)
                self.send("chunk", **payload)
                pcm += chunk
            self.assertTrue(decoded)
            self.assertLess(sum(map(len, decoded)), len(pcm))
            result = self.send("chunk", offset=len(pcm), audio="", final=True)
            self.assertIn("skill", result["text"])
            self.assertEqual(b"".join(decoded), pcm)
            self.send("accurate")

    def test_five_lost_responses_replay_only_the_same_segment_and_never_duplicate_audio(self):
        decoded = []
        self.stream.decode = lambda _, data: decoded.append(data) or "skill"
        audio = b"\x10\x20" * SECOND
        for i in range(5):
            payload = dict(offset=i*len(audio), audio=base64.b64encode(audio).decode(), final=i==4)
            first = self.send("chunk", **payload)
            again = self.send("chunk", **payload)
            self.assertEqual(first, again)
            self.assertEqual(first["nextOffset"], (i+1)*len(audio))
            self.assertEqual(first["final"], i==4)
            if i != 4:
                self.assertNotIn("text", first)
        self.assertEqual(b"".join(decoded), audio*5)
        self.assertEqual(first["text"], "skill")
        conflict = dict(payload, audio=base64.b64encode(bytes(len(audio))).decode())
        self.assertRaises(ValueError, self.send, "chunk", **conflict)
        self.assertEqual(b"".join(decoded), audio*5)

    def test_order_and_ack(self):
        pcm = b'\x00\x01'*SECOND
        chunk = dict(audio=base64.b64encode(pcm).decode(), offset=0)
        self.assertRaises(ValueError, self.send, 'chunk', audio='', offset=20)
        self.send('chunk', **chunk)
        self.send('chunk', **chunk)
        self.assertRaises(ValueError, self.send, 'incorrect')
        self.assertFalse(self.stream.handle(dict(op='pull'), mac=True))
        result = self.send('chunk', audio='', offset=len(pcm), final=True)
        self.send('incorrect')
        self.send('cancel')
        with patch('voice_stream.time.time', return_value=10**10):
            self.stream.clean()
        sample = self.stream.handle(dict(op='pull'), mac=True)
        self.assertEqual(sample['text'], result['text'])
        self.assertEqual(base64.b64decode(sample['audio']), wav(pcm))
        dest = self.root/'mac'
        ack = archive(sample, dest)
        correction = next(dest.rglob('correction.txt'))
        correction.write_text('Skill')
        archive(sample, dest)
        self.assertEqual(correction.read_text(), 'Skill')
        self.assertRaises(ValueError, self.stream.handle, dict(ack, sha256='bad'), mac=True)
        self.stream.handle(ack, mac=True)
        self.assertFalse(self.stream.handle(dict(op='pull'), mac=True))

    def test_discard_and_expiry(self):
        for action in ['accurate', 'cancel', 'timeout']:
            self.send('chunk', audio='AQI=', offset=0, final=True)
            if action == 'timeout':
                with patch('voice_stream.time.time', return_value=10**10):
                    self.stream.clean()
            else:
                self.send(action)
            self.assertTrue(self.send('incorrect')['expired'])
