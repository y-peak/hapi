"""Frozen projection recovery, using only a temporary Hub and fake Mac runtime."""
import importlib.util
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import Mock, patch
import uuid


def load(name):
    spec = importlib.util.spec_from_file_location(name, Path(__file__).with_name(name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class RepairTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.tid, self.old, self.new = [str(uuid.uuid4()) for _ in range(3)]
        (self.root / "worker.key").write_text("fixture")
        with patch.object(Path, "cwd", return_value=self.root):
            self.s = load("server")
        self.s.database = str(self.root / "test.db")
        with sqlite3.connect(self.s.database) as db:
            db.execute("CREATE TABLE sessions(id, metadata, namespace, created_at, updated_at)")
            db.execute("CREATE TABLE messages(session_id, invoked_at, local_id)")
        self.sessions = {}
        self.add(self.old, True)
        self.s.agent(dict(titles={self.tid: "fixture"}, sidebar={}))
        self.s.call = self.call

    def add(self, sid, frozen):
        meta = dict(codexSessionId=self.tid, conversationHistoryDiverged=frozen,
                    codexRuntime=dict(kind="attached", state="history-changed" if frozen else "attached"))
        self.sessions[sid] = dict(id=sid, active=not frozen, metadata=meta)
        with sqlite3.connect(self.s.database) as db:
            db.execute("INSERT INTO sessions VALUES(?,?,'default',?,?)",
                       (sid, json.dumps(meta), len(self.sessions), 9 if frozen else 2))

    def call(self, auth, path):
        if path == "sessions":
            return json.dumps(dict(sessions=list(self.sessions.values())))
        return json.dumps(dict(session=self.sessions[path.split("/")[1]]))

    def test_repair_preserves_old_copy_without_resurrecting_or_resending_it(self):
        s = self.s
        self.assertTrue(s.status("auth", None)["threads"][0]["frozen"])
        with sqlite3.connect(s.database) as db:
            db.execute("INSERT INTO messages VALUES(?,NULL,'queued')", (self.old,))
        results = []
        thread = threading.Thread(target=lambda: results.append(s.action("auth", "repair", self.tid, self.old)), daemon=True)
        thread.start()
        for _ in range(100):
            job = s.agent({})
            if "key" in job:
                break
            time.sleep(.01)
        self.assertEqual(job["payload"], {"sid": self.old})
        self.assertFalse(s.action("auth", "repair", self.tid, self.old)["ok"])
        self.add(self.new, False)
        s.agent(dict(key=job["key"], result=dict(ok=True, sid=self.new)))
        thread.join(2)
        self.assertEqual(results, [dict(ok=True, sid=self.new, oldQueue=True)])
        self.assertTrue(s.has_old_queue(self.old))
        self.assertFalse(s.has_old_queue(self.new))
        self.assertIn(self.old, self.sessions)
        self.assertEqual(s.status("auth", None)["hubSessionIds"], [self.new])
        self.assertFalse(s.action("auth", "repair", self.tid, self.old)["ok"])
        del self.sessions[self.new]
        self.assertNotIn("sid", s.status("auth", None)["threads"][0])

    def test_wrong_binding_active_or_pending_permission_cannot_dispatch(self):
        self.assertFalse(self.s.action("auth", "repair", self.tid, self.new)["ok"])
        self.sessions[self.old]["active"] = True
        self.assertFalse(self.s.action("auth", "repair", self.tid, self.old)["ok"])
        self.sessions[self.old]["active"] = False
        self.sessions[self.old]["pendingRequestsCount"] = 1
        self.assertFalse(self.s.action("auth", "repair", self.tid, self.old)["ok"])
        self.assertNotIn("key", self.s.agent({}))

    def test_auto_reconnect_cannot_recreate_removed_view_or_attach_frozen_copy(self):
        fake = Mock(cfg={"apiUrl": "https://fixture.invalid"}, bearer="fixture")
        with patch.dict(sys.modules, {"api": fake}), patch.object(Path, "home", return_value=self.root):
            local = load("select_session")
        root = local.base / self.tid
        view = root / uuid.uuid4().hex
        view.mkdir(parents=True)
        (root / "current").write_text(view.name)
        (root / "session").write_text(self.old)
        local.api = lambda path: json.loads(self.call(None, path))
        for status in (b"404", b"200"):
            local.sp.check_output.return_value = status
            with self.assertRaises(ValueError):
                local.connect(dict(threadId=self.tid), expected_sid=self.old)
            self.assertEqual((root / "session").read_text(), self.old)
            self.assertEqual((root / "current").read_text(), view.name)
        local.sp.Popen.assert_not_called()

    def test_only_frozen_repair_uses_new_view_and_verifies_identity_before_switch(self):
        fake = Mock(cfg={"apiUrl": "https://fixture.invalid"}, bearer="fixture")
        with patch.dict(sys.modules, {"api": fake}), patch.object(Path, "home", return_value=self.root):
            local = load("select_session")
        root = local.base / self.tid
        view = root / uuid.uuid4().hex
        view.mkdir(parents=True)
        (root / "current").write_text(view.name)
        sid = root / "session"
        sid.write_text(self.old)
        local.api = lambda path: json.loads(self.call(None, path))
        local.sp.check_output.return_value = b"200"
        local.sp.Popen.return_value.poll.return_value = 1
        row = dict(threadId=self.tid)
        local.connect(row)
        self.assertNotIn("--new-view", local.sp.Popen.call_args.args[0])
        local.connect(row, repair_sid=self.old)
        self.assertEqual(sid.read_text(), self.old)
        self.assertIn("--new-view", local.sp.Popen.call_args.args[0])
        self.add(self.new, False)

        def launch(args, stdout, **kwargs):
            stdout.write("Attached HAPI session: " + self.new)
            stdout.flush()
            return Mock(poll=lambda: None)

        local.sp.Popen.side_effect = launch
        self.sessions[self.new]["metadata"]["codexSessionId"] = "another"
        with self.assertRaises(ValueError):
            local.connect(row, repair_sid=self.old)
        self.assertEqual(sid.read_text(), self.old)
        self.sessions[self.new]["metadata"]["codexSessionId"] = self.tid
        local.connect(row, repair_sid=self.old)
        self.assertEqual(sid.read_text(), self.new)
        with self.assertRaises(ValueError):
            local.connect(row, repair_sid=self.old)

    def test_late_success_recovers_only_the_verified_successor(self):
        fake = Mock(cfg={"apiUrl": "https://fixture.invalid"}, bearer="fixture")
        with patch.dict(sys.modules, {"api": fake}), patch.object(Path, "home", return_value=self.root):
            local = load("select_session")
        root = local.base / self.tid
        view = root / uuid.uuid4().hex
        records = view / "codex-runtimes"
        records.mkdir(parents=True)
        (root / "current").write_text(view.name)
        (root / "session").write_text(self.old)
        for sid, previous in ((self.old, None), (self.new, self.old)):
            (records / (sid + ".json")).write_text(json.dumps(
                dict(supersedes=previous, sessions={sid: dict(threadId=self.tid)})))
        self.add(self.new, False)
        local.api = lambda path: json.loads(self.call(None, path))
        local.sp.check_output.return_value = b"200"
        local.connect(dict(threadId=self.tid))
        self.assertEqual((root / "session").read_text(), self.new)
        local.sp.Popen.assert_not_called()
