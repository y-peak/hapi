import tempfile
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch

import mac_workspace as mac


class WorkspaceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        home = Path(temp.name).resolve()
        self.base = home / "Documents/Codex"
        self.base.mkdir(parents=True)
        settings = patch.multiple(mac, HOME=home, BASE=self.base)
        settings.start()
        self.addCleanup(settings.stop)
        self.projects = []

    def call(self, method, args):
        if method == "project/list":
            return dict(data=self.projects)
        if method == "project/create":
            obj = dict(args, id=str(uuid.uuid4()))
            self.projects.append(obj)
            return dict(project=obj)
        if method == "thread/start":
            self.started = args
            record = self.base / ".history"
            record.touch()
            return dict(thread=dict(args, id=str(uuid.uuid4()), path=str(record)))
        if method == "thread/name/set":
            return {}
        self.fail(method)

    def request(self, op, **kwargs):
        return mac.workspace(dict(op=op, key=str(uuid.uuid4()), **kwargs), self.call, lambda tid: dict(ok=True))

    def test_containment(self):
        (self.base / "link").symlink_to(mac.HOME)
        for path in ["..", "/tmp", "link", ".hidden", "child/../child"]:
            self.assertFalse(self.request("start", path=path)["ok"])
        self.assertFalse(self.request("folder", name="../escape")["ok"])
        self.assertFalse(self.request("start", root="stale")["ok"])
        self.assertEqual(self.request("list")["folders"], [])

    def test_create_and_start(self):
        self.assertTrue(self.request("folder", name="小说")["ok"])
        self.assertFalse(self.request("folder", name="小说")["ok"])
        result = self.request("project", path="小说", name="工作室")
        self.assertTrue(self.request("start", root=result["root"])["ok"])
        self.assertEqual(self.started["projectId"], self.projects[0]["id"])
        self.assertEqual(self.started["cwd"], str(self.base / "小说"))
        self.assertTrue(self.request("start")["ok"])
        self.assertNotIn("projectId", self.started)

    def test_mount_and_downloads(self):
        disk = mac.HOME.parent / ("peak-test-" + uuid.uuid4().hex)
        disk.mkdir()
        self.addCleanup(disk.rmdir)
        repo = disk / "小说仓库"
        repo.mkdir()
        self.addCleanup(repo.rmdir)
        (mac.HOME / "Downloads").mkdir()
        with patch.object(mac, "volumes", return_value=[disk]):
            rows = self.request("list")["locations"]
            key = next(r["id"] for r in rows if r["name"] == disk.name)
            self.assertIn("Downloads", [r["id"] for r in rows])
            self.assertEqual(self.request("list", root=key)["folders"], [repo.name])
            self.assertFalse(self.request("start", root=key)["ok"])
            self.assertTrue(self.request("start", root=key, path=repo.name)["ok"])
            self.assertEqual(self.started["cwd"], str(repo))
            self.assertTrue(self.request("project", root=key, path=repo.name, name="写作")["ok"])
        with patch.object(mac, "volumes", return_value=[]):
            self.assertFalse(self.request("start", root=key, path=repo.name)["ok"])

    def test_blocked_directory_does_not_block_other_folders(self):
        import threading
        gate = threading.Event()
        try:
            with patch.object(mac, "scan", side_effect=lambda *_: gate.wait(2)):
                with self.assertRaises(TimeoutError):
                    mac.children(self.base, [], timeout=.02)
            self.assertIn("Documents", mac.children(mac.HOME, []))
        finally:
            gate.set()
