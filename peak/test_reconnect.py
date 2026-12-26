import tempfile
import unittest
import uuid
from pathlib import Path

from reconnect import Recovery, eligible, connections


class RecoveryTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.path = self.base / "reconnect.json"
        self.tid, self.sid = str(uuid.uuid4()), str(uuid.uuid4())
        self.live = {self.tid: self.sid}

    def test_process_usage_aggregates_exact_attachments_without_arguments(self):
        from reconnect import process_usage
        from unittest.mock import patch
        row = f"  8192  1.5 /fixture/hapi attach {self.tid} --socket /fixture/a"
        with patch("subprocess.check_output",return_value=row+"\n"+row+" --new-view\n"+row+" other"):
            self.assertEqual(process_usage("/fixture/hapi", "/fixture/a", [self.tid]),
                             {self.tid: dict(count=2,rssKiB=16384,cpu=3.0)})

    def test_restart_recovers_only_previously_attached(self):
        state = Recovery(self.path)
        state.observe(1, self.live, 0)
        self.assertIsNone(state.next(1))
        state.observe(2, {}, 2)
        self.assertEqual(state.next(3), (self.tid, self.sid))
        state = Recovery(self.path)
        state.observe(2, {}, 4)
        self.assertEqual(state.next(4), (self.tid, self.sid))
        state.observe(2, self.live, 5)
        self.assertIsNone(state.next(6))

    def test_release_and_unsynced_do_not_reconnect(self):
        state = Recovery(self.path)
        state.observe(1, self.live, 0)
        state.forget(self.tid)
        state.observe(2, {}, 3)
        self.assertIsNone(state.next(4))
        state.observe(2, self.live, 5)
        state.observe(2, {}, 10)
        self.assertIsNone(state.next(11))
        state.observe(2, {}, 50)
        state.observe(3, {}, 51)
        self.assertIsNone(state.next(52))

    def test_old_socket_disappears_before_new_socket(self):
        state = Recovery(self.path)
        state.observe(1, self.live, 0)
        state.observe(1, {}, 3)
        state.observe(2, {}, 6)
        self.assertEqual(state.next(7), (self.tid, self.sid))
        for now in (7, 100, 200):
            state.failed(self.tid, now)
            self.assertIsNone(state.next(now))
        self.assertIsNone(state.next(500))

    def test_confirm_local_process_and_session(self):
        folder = self.base / self.tid
        view = folder / uuid.uuid4().hex
        view.mkdir(parents=True)
        (folder / 'current').write_text(view.name)
        (folder / 'session').write_text(self.sid)
        (view / 'connect.log').write_text('Attached HAPI session: ' + self.sid + '\n')
        self.assertEqual(connections(self.base, [self.tid]), self.live)
        self.assertEqual(connections(self.base, []), {})
        (folder / 'session').write_text(str(uuid.uuid4()))
        self.assertEqual(connections(self.base, [self.tid]), {})

    def test_refuse_changed_or_busy_session(self):
        session = dict(active=False, metadata=dict(codexSessionId=self.tid, codexRuntime=dict(kind='attached', state='unavailable')))
        self.assertTrue(eligible(session, self.tid))
        for key in ('active', 'thinking', 'pendingRequestsCount', 'attachedJob'):
            self.assertFalse(eligible(dict(session, **{key: True}), self.tid))
        self.assertFalse(eligible(session, str(uuid.uuid4())))
        session['metadata']['conversationHistoryDiverged'] = True
        self.assertFalse(eligible(session, self.tid))

    def test_new_socket_while_old_bridge_is_exiting(self):
        state = Recovery(self.path)
        state.observe(1, self.live, 0)
        state.observe(2, self.live, 2)
        self.assertIsNone(state.next(2))
        state.observe(2, {}, 6)
        self.assertEqual(state.next(6), (self.tid, self.sid))

    def worker_fixture(self):
        import importlib.util
        import sys
        import threading
        import time
        from unittest.mock import Mock, patch

        (self.base / 'worker.key').write_text('x' * 64)
        source = Path(__file__).with_name("worker.py")
        spec = importlib.util.spec_from_file_location("fixture_worker", source)
        worker = importlib.util.module_from_spec(spec)
        local = Mock(base=self.base)
        local.sock.stat.return_value.st_ino = 1
        modules = {'api': Mock(), 'select_session': local, 'websockets.sync.client': Mock()}
        with patch.dict(sys.modules, modules), patch.object(Path, "resolve", return_value=self.base / "worker.py"), patch.object(sys, 'path', list(sys.path)):
            spec.loader.exec_module(worker)
        worker.codex = self.base
        worker.snapshot = lambda _: ({self.tid: "Fixture"}, {})
        worker.prepare = lambda _: dict(ok=True)
        return worker, local

    def test_blocked_folder_only_pauses_affected_attachments_and_resumes_on_recovery(self):
        import sqlite3
        from unittest.mock import Mock, patch
        worker, _ = self.worker_fixture()
        ws = worker.delivery.Workspaces(self.base)
        self.addCleanup(ws.close)
        same, other = str(uuid.uuid4()), str(uuid.uuid4())
        with sqlite3.connect(self.base / "state_5.sqlite") as db:
            db.execute("CREATE TABLE threads(id TEXT, cwd TEXT, archived INTEGER)")
            db.executemany("INSERT INTO threads VALUES(?,?,0)", [(self.tid,"/denied"),(same,"/denied"),(other,"/allowed")])
        worker.restore = Mock(return_value=dict(ok=True, sid=self.sid))
        with patch("delivery.probe", side_effect=lambda p: "timeout" if p == "/denied" else "ok") as probe:
            for tid in (self.tid, same):
                call = worker.reconnect_one(tid, self.sid, workspaces=ws)
                self.assertTrue(call["paused"])
                self.assertIn("超时", call["error"])
                self.assertNotIn("授权", call["error"])
            worker.restore.assert_not_called()
            self.assertTrue(worker.reconnect_one(other, self.sid, workspaces=ws)["ok"])
            self.assertEqual(probe.call_count, 2)
        state = Recovery(self.path)
        state.pending = {self.tid:self.sid, other:self.sid}
        state.pause(self.tid, 1)
        self.assertEqual(state.next(2), (other, self.sid))
        state.confirm(other, self.sid)
        self.assertIsNone(state.next(25))
        self.assertEqual(state.next(35), (self.tid, self.sid))
        with patch("delivery.time.monotonic", return_value=10**10), patch("delivery.probe", return_value="ok"):
            self.assertTrue(worker.reconnect_one(self.tid, self.sid, workspaces=ws)["ok"])

    def test_blocked_quota_does_not_delay_receipts_or_consume_next_command(self):
        import threading
        from unittest.mock import Mock
        worker, local = self.worker_fixture()
        busy, release, receipt = threading.Event(), threading.Event(), threading.Event()
        def slow(*args):
            busy.set()
            release.wait(2)
            return dict(ok=True)
        def post(data):
            if data["key"] == "ack" and data.get("resultOnly") and data["result"].get("ok"):
                receipt.set()
            return dict(ok=True)
        worker.read_quota = slow
        worker.delivery = Mock(Workspaces=Mock(), inspect=Mock(return_value=dict(ok=True)))
        worker.post = post
        reads = worker.Reads()
        try:
            reads.submit(dict(op="quota", key="slow", payload=None), {self.tid})
            self.assertTrue(busy.wait(.5))
            reads.submit(dict(op="delivery", key="ack", payload=dict(tid=self.tid)), {self.tid})
            self.assertTrue(receipt.wait(.5))
            self.assertFalse(release.is_set())
        finally:
            release.set()
            reads.close()

    def test_worker_stays_online_and_services_reads_during_replay(self):
        import threading
        import time
        from unittest.mock import Mock, patch
        class Done(BaseException):
            pass

        worker, local = self.worker_fixture()
        started, finish = threading.Event(), threading.Event()
        polls = []
        reads = []

        def restore(tid, expected_sid, repair_sid):
            started.set()
            if not finish.wait(3):
                raise TimeoutError()
            return dict(ok=True, sid=self.sid)

        def post(data):
            polls.append(data)
            if len(polls) == 1:
                local.sock.stat.return_value.st_ino = 2
            if len(polls) == 3:
                if not started.wait(1):
                    raise Done()
                return dict(key="read", op="mac", payload=dict(op="memory-get"))
            if data.get("key") == "read":
                reads.append(data["result"])
            if len(polls) == 7:
                finish.set()
            if len(polls) == 11:
                raise Done()
            return {}

        worker.post = post
        worker.restore = Mock(side_effect=restore)
        worker.time = Mock()
        worker.time.monotonic.side_effect = lambda: len(polls) * 5
        worker.time.sleep.side_effect = lambda _: time.sleep(0.005)
        with patch("reconnect.running", return_value=[]), patch("reconnect.connections", side_effect=lambda *_: self.live if not polls else {}):
            with self.assertRaises(Done):
                worker.run()
        self.assertEqual(len(polls), 11)
        self.assertEqual(reads, [dict(ok=True)])
        worker.restore.assert_called_once_with(self.tid, expected_sid=self.sid, repair_sid=None)
