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
