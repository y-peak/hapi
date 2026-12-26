"""Receipt and narrow, read-only workspace checks on synthetic Mac sessions."""
import json
from pathlib import Path
import sqlite3
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch
import uuid

import delivery


class DeliveryTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.tid, self.sid = str(uuid.uuid4()), str(uuid.uuid4())
        ident = uuid.uuid4().hex
        root = self.root / self.tid
        self.view = root / ident
        folder = self.view / "codex-runtimes/queues"
        folder.mkdir(parents=True)
        (root / "current").write_text(ident)
        (root / "session").write_text(self.sid)
        (self.view / "connect.log").write_text("Attached HAPI session: " + self.sid + "\n")
        self.ack = folder / (self.sid + ".delivery.json")
        self.ledger = folder / (self.sid + ".queue.json")
        self.request = dict(tid=self.tid, sid=self.sid, ids=["one", "two"], probe=False)
        with sqlite3.connect(self.root / "state_5.sqlite") as db:
            db.execute("CREATE TABLE threads(id, cwd, archived)")
            db.execute("INSERT INTO threads VALUES(?,?,0)", (self.tid, str(self.root)))

    def test_early_ack_does_not_need_the_ledger_and_never_returns_content(self):
        self.ack.write_text('["one","unrequested"]')
        self.ledger.write_text("unreadable")
        self.assertEqual(delivery.received(self.root, self.request), ["one"])
        self.ack.unlink()
        self.ledger.write_text(json.dumps(dict(entries=dict(
            two=dict(state="queued", input=["SECRET"]), one=dict(state="canceled")))))
        self.assertEqual(delivery.received(self.root, self.request), ["two"])
        self.assertIsNone(delivery.received(self.root, dict(self.request, sid=str(uuid.uuid4()))))
        with self.assertRaises(ValueError):
            delivery.received(self.root, dict(self.request, sid="../../foo"))

    def test_probe_does_not_return_a_path_or_conflate_timeout_with_denial(self):
        self.assertEqual(delivery.probe(self.root), "ok")
        self.assertEqual(delivery.probe(self.root / "missing"), "missing")
        with patch("delivery.subprocess.run", side_effect=subprocess.TimeoutExpired("test", 1)):
            self.assertEqual(delivery.probe(self.root), "timeout")
        with patch("delivery.subprocess.run", return_value=Mock(returncode=13)):
            self.assertEqual(delivery.probe(self.root), "denied")

    def test_only_stalled_session_probes_workspace_and_results_expire(self):
        ws = delivery.Workspaces(self.root)
        self.addCleanup(ws.close)
        reader = Mock(return_value=dict(states={self.tid: dict(status="inProgress", startedAt=20)}))
        self.ack.write_text('["one"]')
        with patch("delivery.probe", return_value="denied") as probe:
            r = delivery.inspect(self.root, self.request, ws, reader)
            self.assertEqual(r["activeSince"], 20)
            probe.assert_not_called()
            reader.side_effect = TimeoutError()
            for _ in range(2):
                r = delivery.inspect(self.root, dict(self.request, probe=True), ws, reader)
            self.assertEqual(r["health"], dict(bridge="online", workspace="denied", codex="timeout"))
            self.assertEqual(r["received"], ["one"])
            self.assertEqual(ws.known([self.tid, "unknown"]), {self.tid: "denied"})
            probe.assert_called_once()
            with patch("delivery.time.monotonic", return_value=10**12):
                self.assertEqual(ws.known([self.tid]), {})
            self.assertNotIn(str(self.root), json.dumps(r))
