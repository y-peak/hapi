"""Only synthetic sidebar data. No access to the user's Codex or Hub."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from thread_actions import fork_parents, organize, PINNED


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
