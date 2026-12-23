"""Use synthetic PCM and a private HTTP fixture only."""
import tempfile
import threading
import unittest
from unittest.mock import patch

import connect
import qwen_bridge as b


class BridgeChecks(unittest.TestCase):
    def setUp(self):
        server = b.HTTPServer(('127.0.0.1', 0), b.Handler)
        server.auth = b'Bearer fixture'
        self.port = server.server_port
        self.addCleanup(server.server_close)
        thread = threading.Thread(target=server.serve_forever, args=(.02,), daemon=True)
        thread.start()
        self.addCleanup(thread.join, 2)
        self.addCleanup(server.shutdown)

    def send(self, key='fixture'):
        return connect.transcribe(self.port, key, connect.sample(), 'wav', connect.QWEN)

    def test_offline_is_not_silence(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(b, 'SOCK', folder+'/missing'):
            with self.assertRaisesRegex(RuntimeError, '503'):
                self.send()

    def test_pcm_and_auth(self):
        with patch.object(b, 'mac', return_value='GitHub 和 Codex') as worker:
            with self.assertRaisesRegex(RuntimeError, '403'):
                self.send('other')
            worker.assert_not_called()
            self.assertEqual(self.send(), 'GitHub 和 Codex')
            worker.assert_called_once_with(bytes(32000))

    def test_truncated_response_is_not_success(self):
        with patch.object(b.socket, 'socket') as factory:
            reader = factory.return_value.__enter__.return_value.makefile.return_value.__enter__.return_value
            reader.read.side_effect = [b'\x00\x00\x00\x04', b'ABC']
            with self.assertRaises(ConnectionError):
                b.mac(bytes(32000))
