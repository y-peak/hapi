import json
import sqlite3
import tempfile
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch

import mac_workspace as mac
import project_sidebar as sidebar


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
        self.dbfile = home / ".codex/.codex-global-state.sqlite"
        self.dbfile.parent.mkdir()
        self.db = sqlite3.connect(self.dbfile, isolation_level=None)
        self.addCleanup(self.db.close)
        self.db.executescript("""PRAGMA user_version=1;
            CREATE TABLE settings(scope TEXT, key TEXT, value TEXT, PRIMARY KEY(scope,key));""")

    def put(self, key, value):
        self.db.execute("INSERT OR REPLACE INTO settings VALUES('global',?,?)", (key, json.dumps(value)))

    def get(self, key):
        row = self.db.execute("SELECT value FROM settings WHERE scope='global' AND key=?", (key,)).fetchone()
        return json.loads(row[0]) if row else None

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

    def test_initial_catalog_does_not_scan_protected_documents(self):
        with patch.object(mac, "children", side_effect=PermissionError) as scan:
            catalog = self.request("list")
            self.assertTrue(catalog["ok"])
            scan.assert_not_called()
            key = next(row["id"] for row in catalog["locations"] if row["name"] == "Codex")
            self.assertTrue(key)
            self.assertFalse(self.request("list", root=key)["ok"])
            scan.assert_called_once()
        (self.base / "nested").mkdir()
        self.assertEqual(self.request("list", root=key)["folders"], ["nested"])

    def test_missing_default_cannot_block_catalog_or_bypass_validation(self):
        self.base.rmdir()
        catalog = self.request("list")
        self.assertTrue(catalog["ok"])
        self.assertNotIn("Codex", [row["name"] for row in catalog["locations"]])
        self.assertFalse(catalog["selectable"])
        self.assertFalse(self.request("start")["ok"])
        self.assertFalse(self.request("list", path="test")["ok"])
        self.assertFalse(self.request("list", root="codex")["ok"])

    def test_containment(self):
        (self.base / "link").symlink_to(mac.HOME)
        for path in ["..", "/tmp", "link", ".hidden", "child/../child"]:
            self.assertFalse(self.request("start", path=path)["ok"])
        self.assertFalse(self.request("folder", name="../escape")["ok"])
        self.assertFalse(self.request("start", root="stale")["ok"])
        self.assertEqual(self.request("list")["folders"], [])

    def test_memory_is_confirmed_before_attach(self):
        events = []
        def persist(data):
            events.append((data["op"], data["tid"], data["mode"]))
            return dict(ok=True)
        def attach(tid):
            self.assertEqual(events, [("initialize", tid, "off")])
            return dict(ok=True)
        payload = dict(op="start", memory="off", revision="0-0")
        with patch("memory_policy.policy", side_effect=persist):
            self.assertTrue(mac.workspace(payload, self.call, attach)["ok"])
        with patch("memory_policy.policy", return_value=dict(ok=False)):
            self.assertFalse(mac.workspace(payload, self.call, lambda _: self.fail("attached"))["ok"])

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

    def test_empty_project_then_multiple_threads_and_retry(self):
        self.put("project-order", ["other"])
        self.put("thread-project-assignments", {"old": {"projectKind": "remote"}})
        first = self.request("project", name="写作")
        self.assertTrue(first["ok"])
        self.assertFalse(hasattr(self, "started"))
        pid = self.projects[0]["id"]
        self.assertEqual(self.get("local-projects")[pid]["rootPaths"], [str(self.base)])
        self.assertEqual(self.request("project", name="写作")["root"], first["root"])
        self.assertFalse(self.request("project", name="其他")["ok"])
        self.assertEqual(len(self.projects), 1)
        for _ in range(2):
            self.assertTrue(self.request("start", root=first["root"])["ok"])
            self.assertEqual(self.started["projectId"], pid)
        assignments = self.get("thread-project-assignments")
        self.assertEqual(assignments.pop("old"), {"projectKind": "remote"})
        self.assertEqual(len(assignments), 2)
        self.assertEqual(set(assignments), set(self.get("thread-project-membership-host-ids")))
        self.assertTrue(all(a["projectId"] == pid for a in assignments.values()))
        self.assertEqual(self.get("project-order"), [pid, "other"])

    def test_legacy_desktop_id_preferred_and_duplicate_not_deleted(self):
        self.projects = [dict(name="应用", id=pid, roots=[dict(path=str(self.base))])
                         for pid in ("old", "canonical")]
        self.put(sidebar.MAPPING, {"local:" + str(self.dbfile.parent): {"alias": "canonical"}})
        self.put("local-projects", {"alias": dict(id="alias", name="应用", rootPaths=[str(self.base)])})
        result = self.request("list")
        self.assertEqual(len(result["projects"]), 1)
        self.assertTrue(self.request("start", root=result["projects"][0]["id"])["ok"])
        self.assertEqual(self.started["projectId"], "canonical")
        self.assertEqual(list(self.get("thread-project-assignments").values()),
                         [dict(projectKind="local", projectId="alias")])
        self.assertEqual(len(self.projects), 2)

    def test_distinct_roots_with_same_name(self):
        for rel in ("one", "two"):
            (self.base / rel).mkdir()
            self.assertTrue(self.request("project", name="项目", path=rel)["ok"])
        self.assertEqual(len(self.request("list")["projects"]), 2)
        self.assertEqual(len(self.get("local-projects")), 2)

    def test_registration_rolls_back_and_retry_reuses_server_project(self):
        self.put("project-order", {})
        result = self.request("project", name="重试")
        self.assertFalse(result["ok"])
        self.assertIsNone(self.get("local-projects"))
        self.assertEqual(len(self.projects), 1)
        self.put("project-order", [])
        self.assertTrue(self.request("project", name="重试")["ok"])
        self.assertEqual(len(self.projects), 1)

    def test_unknown_schema_blocks_creation_but_allows_browsing(self):
        self.db.execute("PRAGMA user_version=2")
        self.assertFalse(self.request("project", name="项目")["ok"])
        self.assertEqual(self.projects, [])
        self.assertTrue(self.request("list")["ok"])

    def test_projectless_and_foreign_memberships_are_preserved(self):
        self.put("projectless-thread-ids", ["excluded"])
        self.put("thread-project-membership-host-ids", {"foreign": "remote"})
        p = dict(id="proj", name="应用", roots=[dict(path=str(self.base))])
        for tid in ("excluded", "foreign"):
            with self.assertRaises(sidebar.SidebarError):
                sidebar.register(mac.HOME, p, tid)
        self.assertIsNone(self.get("local-projects"))
        self.assertIsNone(self.get("thread-project-assignments"))

    def test_unified_order_only_for_unambiguous_sidebar(self):
        for n in (1, 2):
            scope = "electron-owner-atoms:" + str(n)
            self.db.execute("INSERT INTO settings VALUES(?,?,?)", (scope, sidebar.ORDER, '["existing"]'))
            rel = str(n)
            (self.base / rel).mkdir()
            self.assertTrue(self.request("project", name="项目" + rel, path=rel)["ok"])
        orders = [json.loads(row[0]) for row in self.db.execute(
            "SELECT value FROM settings WHERE key=? ORDER BY scope", (sidebar.ORDER,))]
        self.assertEqual(orders, [["codex:project:" + self.projects[0]["id"], "existing"], ["existing"]])

    def test_missing_desktop_does_not_create_an_empty_database(self):
        self.db.close()
        self.dbfile.unlink()
        self.assertFalse(self.request("project", name="写作")["ok"])
        self.assertFalse(self.dbfile.exists())
        self.assertTrue(self.request("list")["ok"])
        self.assertTrue(self.request("start")["ok"])
