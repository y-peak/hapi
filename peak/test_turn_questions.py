import json
import unittest
from turn_questions import latest, async_ids


def question(key):
    return dict(type="agentMessage", delivery="async", id=key,
                questions=[dict(title="private question"), dict(title="second")])


class TurnQuestionsTest(unittest.TestCase):
    def test_only_latest_batch_and_its_exact_native_ids(self):
        row = dict(status="inProgress", id="t", items=[question("old"), question("new"), dict(type="other")])
        result = async_ids("mac", row)
        self.assertEqual(len(result), 2)
        for i, entry in enumerate(result):
            thread, native = json.loads(entry.removeprefix("codex-async-question:"))
            self.assertEqual(thread, "mac")
            self.assertEqual(json.loads(native), ["request_user_input_async", "new", i])
        self.assertNotIn("private", str(result))

    def test_closed_or_superseded_turn_is_never_read_as_waiting(self):
        for status in ("completed", "interrupted", "failed", "unknown"):
            calls = []
            def rpc(method, params):
                calls.append(params["itemsView"])
                self.assertEqual((params["limit"], params["sortDirection"]), (1, "desc"))
                return dict(data=[dict(id="last", status=status, items=[question("stale")])])
            self.assertEqual(latest("mac", rpc, True)["questionIds"], [])
            self.assertEqual(calls, ["notLoaded"])

    def test_completion_during_lookup_wins(self):
        rows = iter([dict(id="a", status="inProgress"),
                     dict(id="a", status="interrupted", items=[question("stale")])])
        state = latest("mac", lambda *_: dict(data=[next(rows)]), True)
        self.assertEqual(state["questionIds"], [])
        self.assertEqual(state["status"], "interrupted")

    def test_task_monitor_never_fetches_content(self):
        def rpc(method, params):
            self.assertEqual(params["itemsView"], "notLoaded")
            return dict(data=[dict(id="a", status="inProgress")])
        self.assertNotIn("questionIds", latest("mac", rpc))
