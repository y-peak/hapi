"""Only synthetic sidebar data. No access to the user's Codex or Hub."""
import json
import sqlite3
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from thread_actions import fork_parents, organize, PINNED, snapshot


class SidebarTest(unittest.TestCase):
    def setUp(self):
        self.call, self.attach = Mock(), Mock()
        self.tid = "00000000-1111-2222-3333-444444444444"
        self.child = "00000000-1111-2222-3333-555555555555"
        self.titles = {self.tid: "Novel"}
        self.sidebar = dict(sections=[dict(id=PINNED, name="Pinned")], locations={})
        patcher = patch("thread_actions.snapshot", return_value=(self.titles, self.sidebar))
        patcher.start()
        self.addCleanup(patcher.stop)

    def run_op(self, op, value="", source=""):
        payload = {"tid": self.tid, "op": op, "value": value, "from": source}
        return organize(payload, self.call, self.attach, None)

    def test_only_local_matching_headers_identify_fork_parents(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            for directory in ("sessions", "archived_sessions", "other"):
                folder = root / directory
                folder.mkdir()
                path = folder / f"rollout-{self.child}.jsonl"
                path.write_text("{")
                self.assertFalse(fork_parents(root, [(self.child, str(path))]))
                path.write_text(json.dumps(dict(type="session_meta", payload=dict(
                    id=self.child, forked_from_id=self.tid))) + "\ninvalid second line")
                self.assertFalse(fork_parents(root, [(self.tid, str(path))]))
                parents = fork_parents(root, [(self.child, str(path))])
                self.assertEqual(parents, set() if directory == "other" else {self.tid})

    def test_invalid_targets_and_names(self):
        self.assertFalse(self.run_op("move", "unknown")["ok"])
        self.assertFalse(self.run_op("move", PINNED, "stale")["ok"])
        self.assertFalse(self.run_op("create-section", "Pinned")["ok"])
        self.assertFalse(self.run_op("rename", "  ")["ok"])
        self.titles.clear()
        self.assertFalse(self.run_op("fork")["ok"])
        self.call.assert_not_called()

    def test_pin_uses_native_section(self):
        self.assertTrue(self.run_op("move", PINNED)["ok"])
        self.call.assert_called_once_with("thread/section/move", dict(threadId=self.tid, sectionId=PINNED))
        self.attach.assert_not_called()

    def test_inheritance_failure_does_not_open_fork(self):
        self.call.return_value = dict(thread=dict(id=self.child, forkedFromId=self.tid))
        data = dict(op="fork", tid=self.tid, value="", revision="0-0")
        data["from"] = ""
        with patch("memory_policy.policy", return_value=dict(ok=False)) as persist:
            self.assertFalse(organize(data, self.call, self.attach, None)["ok"])
            payload = persist.call_args.args[0]
            self.assertEqual((payload["op"], payload["source"], payload["tid"]), ("inherit",self.tid,self.child))
        self.attach.assert_not_called()

    def test_fork_only_attaches_child(self):
        self.titles[self.child] = "Child"
        self.call.return_value = dict(thread=dict(id=self.child, forkedFromId=self.tid))
        self.attach.return_value = dict(ok=True, sid="child-only")
        self.assertEqual(self.run_op("fork")["sid"], "child-only")
        self.attach.assert_called_once_with(self.child)
        self.assertEqual(self.call.call_args_list[0].args[0], "thread/fork")
        self.assertTrue(self.call.call_args_list[0].args[1]["deferGoalContinuation"])

    def test_refuse_source_as_child(self):
        self.call.return_value = dict(thread=dict(id=self.tid, forkedFromId=self.tid))
        with self.assertRaises(ValueError):
            self.run_op("fork")
        self.attach.assert_not_called()

class ProjectSnapshotTest(unittest.TestCase):
    def test_empty_and_populated_projects_and_pinned_thread(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with sqlite3.connect(root / "state_5.sqlite") as db:
                db.executescript("""
                    CREATE TABLE projects(id, name, position);
                    INSERT INTO projects VALUES ('p', '小说', 1), ('empty', '应用', 0);
                    CREATE TABLE thread_sections(id, name);
                    CREATE TABLE threads(id, name, title, thread_section_id, section_position,
                        project_id, archived, agent_path, attached_thread_parent_id, source, updated_at, rollout_path);
                """)
                tid = "00000000-1111-2222-3333-444444444444"
                db.execute("INSERT INTO thread_sections VALUES (?,?)", (PINNED, "Pinned"))
                db.execute("INSERT INTO threads VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                           (tid, "草稿", "", PINNED, 0, "p", 0, None, None, "vscode", 1, str(root / "private")))
            titles, sidebar = snapshot(root)
            self.assertEqual(titles, {tid: "草稿"})
            self.assertEqual(sidebar["projects"], [dict(id="empty", name="应用"), dict(id="p", name="小说")])
            self.assertEqual(sidebar["locations"][tid], dict(projectId="p", sectionId=PINNED, position=0))
            self.assertNotIn(str(root), json.dumps(sidebar))
