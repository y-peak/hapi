"""Offline regression cases. No real Codex profile or Hub is accessed."""

import importlib.util
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import patch


class IndexTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = Path(folder.name)
        (root / "worker.key").write_text("fixture")
        spec = importlib.util.spec_from_file_location(
            "fixture", Path(__file__).with_name("server.py")
        )
        self.s = importlib.util.module_from_spec(spec)
        with patch.object(Path, "cwd", return_value=root):
            spec.loader.exec_module(self.s)
        self.tid = "00000000-1111-2222-3333-444444444444"
        self.s.agent(dict(titles={self.tid: "Novel"}))

    def test_long_poll_wakes_for_command_preview_and_excludes_result_workers(self):
        from concurrent.futures import ThreadPoolExecutor
        import time
        with ThreadPoolExecutor(2) as pool:
            waiting = pool.submit(self.s.agent, dict(waitMs=3000))
            time.sleep(.035)
            self.assertFalse(waiting.done())
            read = pool.submit(self.s.quota)
            cmd = waiting.result(timeout=.9)
            self.assertEqual(cmd["op"], "quota")
            self.assertEqual(self.s.agent(dict(key=cmd["key"], result=dict(ok=True, windows=[1]),
                                               resultOnly=True)), dict(ok=True))
            self.assertTrue(read.result(timeout=1)["ok"])
            waiting = pool.submit(self.s.agent, dict(waitMs=3000))
            fetch = pool.submit(self.s.previews.request, self.tid, "html", "file", 1)
            self.assertNotIn("key", waiting.result(timeout=.9))
            job, = self.s.previews.take()
            self.assertTrue(self.s.previews.accept(job["key"], 0, True, b"{}"))
            self.assertEqual(fetch.result(), b"{}")
            with self.s.lock:
                self.s.commands["pending"] = dict(sent=False, op="monitor", key="job")
            self.assertEqual(self.s.agent(dict(resultOnly=True)), dict(ok=True))
            self.assertFalse(self.s.commands["pending"]["sent"])

    def test_delivery_only_reports_matching_messages_and_distinguishes_previous_turn(self):
        import sqlite3, time, json
        from concurrent.futures import ThreadPoolExecutor
        sid = "11111111-1111-2222-3333-444444444444"
        self.s.database = str(self.s.index.parent / "receipt.db")
        now = int(time.time()*1000)
        with sqlite3.connect(self.s.database) as db:
            db.execute("CREATE TABLE messages(session_id,local_id,received_at,created_at,invoked_at,scheduled_at,delivery_state,seq)")
            db.execute("CREATE INDEX idx_messages_immediate_queued ON messages(session_id,seq) WHERE invoked_at IS NULL AND local_id IS NOT NULL AND scheduled_at IS NULL AND delivery_state='queued'")
            db.executemany("INSERT INTO messages VALUES(?,?,?,?,?,?,?,1)", [
                (sid, key, now-19000, now-100000, called, future, status) for key, called, future, status in (
                    ("a", None, None, "queued"), ("b", None, None, "queued"),
                    ("sent", now, None, "queued"), ("later", None, now, "queued"),
                    ("unsure", None, None, "indeterminate"))])
        mapping = {self.tid: dict(sid=sid, active=True, frozen=False)}
        req = dict(sid=sid, ids=["a", "b", "sent", "later", "unsure", "other"])
        self.assertEqual(self.s.queue_stats([sid])[sid]["count"], 2)
        self.assertIn(self.s.queue_stats([sid])[sid]["oldestSec"], (19,20))
        with patch.object(self.s, "bindings", return_value=mapping), ThreadPoolExecutor(1) as pool:
            self.assertFalse(self.s.delivery("auth", dict(req, sid=self.tid))["ok"])
            for busy in (True, False):
                future = pool.submit(self.s.delivery, "auth", req)
                cmd = self.s.agent(dict(waitMs=1000))
                self.assertEqual(cmd["op"], "delivery")
                self.assertEqual(set(cmd["payload"]["ids"]), {"a", "b"})
                self.assertTrue(cmd["payload"]["probe"])
                self.s.agent(dict(key=cmd["key"], resultOnly=True, result=dict(
                    ok=True, received=["a", "other"], activeSince=(now//1000-30 if busy else None),
                    health=dict(codex="ok",workspace="timeout",cwd="/private",bridge="online"))))
                result = future.result(timeout=1)
                self.assertNotIn("/private", json.dumps(result))
                rows = result["messages"]
                self.assertEqual(rows["a"]["stage"], "waiting" if busy else "mac")
                self.assertEqual(rows["a"]["delayed"], not busy)
                self.assertEqual(rows["b"]["stage"], "hub")
                self.assertEqual(rows["sent"]["stage"], "invoked")
                self.assertEqual(rows["sent"]["invokedAt"], now)
                self.assertEqual(rows["unsure"]["stage"], "unknown")
                self.assertNotIn("later", rows)
                self.assertNotIn("other", rows)
            self.s.seen = 0
            self.assertEqual(self.s.delivery("auth", req)["health"]["agent"], "offline")
            self.assertFalse(self.s.commands)

    def test_reload_probe_never_takes_work_or_refreshes_heartbeat(self):
        self.s.seen = 0
        self.s.commands["pending"] = dict(sent=False, op="monitor", key="job")
        with patch.object(self.s, "has_old_queue", side_effect=[True,False]):
            self.assertFalse(self.s.agent(dict(canReload=self.tid))["idle"])
            self.assertTrue(self.s.agent(dict(canReload=self.tid))["idle"])
        self.assertFalse(self.s.commands["pending"]["sent"])
        self.assertFalse(self.s.online())

    def test_delivery_requires_owner_and_valid_id_batch(self):
        from unittest.mock import Mock
        req = Mock(path="/api/peak/delivery", command="POST",
                   headers={"Authorization": "Bearer a.eyJucyI6ImRlZmF1bHQifQ.b"})
        with patch.object(self.s, "call"), patch.object(self.s, "desktop_owner", return_value=False):
            self.s.Handler.handle_request(req)
            req.send.assert_called_once_with({},403)
        for ids in ([], [""] , ["x"]*33, ["bad/path"], [None]):
            self.assertFalse(self.s.delivery("auth", dict(sid=self.tid, ids=ids))["ok"])

    def test_previews_require_owner_and_current_binding(self):
        import io
        from unittest.mock import Mock
        payload = b'{"sid":"target","kind":"html","ref":"index.html"}'
        req = Mock(headers={"Content-Length": str(len(payload))}, rfile=io.BytesIO(payload))
        with patch.object(self.s, "desktop_owner", side_effect=[False, True, True]), \
             patch.object(self.s, "bindings", side_effect=[{}, {self.tid:dict(sid="target",frozen=False)}]), \
             patch.object(self.s.previews, "request", return_value=b"{}") as fetch:
            self.s.Handler.preview_request(req, "auth", {})
            req.send.assert_called_with({}, 403)
            self.s.Handler.preview_request(req, "auth", {})
            req.send.assert_called_with({}, 404)
            fetch.assert_not_called()
            req.rfile.seek(0)
            self.s.Handler.preview_request(req, "auth", {})
            fetch.assert_called_once_with(self.tid, "html", "index.html")
            req.wfile.write.assert_called_once_with(b"{}")

    def test_monitor_owner_gate(self):
        from unittest.mock import Mock
        req = Mock(path="/api/peak/monitor", command="GET",
                   headers={"Authorization": "Bearer a.eyJucyI6ImRlZmF1bHQifQ.b"})
        with patch.object(self.s, "call"), patch.object(self.s, "desktop_owner", side_effect=[False, True]), \
             patch.object(self.s, "monitor_status", return_value=dict(ok=True)) as handler:
            self.s.Handler.handle_request(req)
            handler.assert_not_called()
            req.send.assert_called_once_with({}, 403)
            self.s.Handler.handle_request(req)
            handler.assert_called_once()

    def test_monitor_queue_excludes_other_messages(self):
        import sqlite3
        path = str(self.s.index.parent / "queue.db")
        with sqlite3.connect(path) as db:
            db.execute("CREATE TABLE messages(session_id, invoked_at, local_id, scheduled_at, delivery_state, created_at)")
            db.executemany("INSERT INTO messages VALUES(?,?,?,?,?,0)", [
                ("s", None, "a", None, "queued"), ("s", None, "b", 300, "queued"),
                ("s", None, "c", None, "failed"), ("s", 123, "d", None, "queued"),
                ("other", None, "e", None, "queued")])
        with patch.object(self.s, "database", path):
            self.assertEqual({k: v["count"] for k,v in self.s.queue_stats(["s","empty"]).items()}, {"s": 1, "empty": 0})

    def test_monitor_live_questions_and_frozen_sessions(self):
        from concurrent.futures import ThreadPoolExecutor
        import json
        import time
        sessions = [dict(id="one", active=True, thinking=True, pendingRequestKinds=["input"],
                         pendingRequests=[dict(kind="input", id="codex-async-question:q")])]
        mapping = {self.tid: dict(sid="one", frozen=False)}
        self.s.database = ":memory:"
        with patch.object(self.s, "call", return_value=json.dumps(dict(sessions=sessions))), \
             patch.object(self.s, "bindings", return_value=mapping), ThreadPoolExecutor(1) as executor:
            for frozen, current, state in [(False, [], "running"), (False, ["codex-async-question:q"], "question"),
                                           (True, [], None)]:
                mapping[self.tid]["frozen"] = frozen
                future = executor.submit(self.s.monitor_status, "auth")
                for _ in range(100):
                    cmd = self.s.agent({})
                    if "key" in cmd:
                        break
                    time.sleep(.005)
                self.assertEqual(cmd["payload"], {} if frozen else {self.tid: True})
                result = dict(ok=True, at=4, cores=2, disk=4, load=1, reports={},
                              questions={self.tid: dict(questionIds=current)})
                self.s.agent(dict(key=cmd["key"], result=result))
                self.assertEqual([s["state"] for s in future.result()["sessions"]], [state] if state else [])
                self.assertFalse(self.s.commands)

    def test_subscription_is_owner_only_and_does_not_modify_cached_quota(self):
        data = dict(ok=True, windows=[dict(remaining=37)], subscriptionUntil=123, subscriptionPlan="Pro")
        with patch.object(self.s, "quota", return_value=data), patch.object(
                self.s, "desktop_owner", side_effect=[False, True]):
            self.assertEqual(self.s.visible_quota({}), dict(ok=True, windows=data["windows"]))
            self.assertEqual(self.s.visible_quota({})["subscriptionUntil"], 123)

    def test_plan_without_date_is_also_owner_only(self):
        data = dict(ok=True, subscriptionPlan="Plus")
        with patch.object(self.s, "quota", return_value=data), patch.object(
                self.s, "desktop_owner", side_effect=[False, True]):
            self.assertEqual(self.s.visible_quota({}), dict(ok=True))
            self.assertEqual(self.s.visible_quota({})["subscriptionPlan"], "Plus")

    def test_desktop_matches_hub_owner_and_namespace(self):
        owner = self.s.index.parent / "fixture-owner.json"
        owner.write_text('{"ownerId":123}')
        with patch.object(self.s, "owner_file", owner):
            self.assertTrue(self.s.desktop_owner(dict(ns="default", uid=123)))
            self.assertFalse(self.s.desktop_owner(dict(ns="other", uid=123)))
            self.assertFalse(self.s.desktop_owner(dict(ns="default", uid=124)))
            self.assertFalse(self.s.desktop_owner(dict(ns="default", uid="123")))
            owner.unlink()
            self.assertFalse(self.s.desktop_owner(dict(ns="default", uid=123)))

    def test_balance_requires_authenticated_owner_even_for_refresh(self):
        import base64
        from unittest.mock import Mock
        token = base64.urlsafe_b64encode(b'{"ns":"default","uid":7}').decode()
        handler = Mock(command="GET", path="/api/peak/balance/refresh",
                       headers={"Authorization": "Bearer a."+token+".b"})
        with patch.object(self.s, "call"), patch.object(self.s, "desktop_owner") as owner, \
             patch.object(self.s.balance, "get") as get:
            owner.return_value = False
            self.s.Handler.handle_request(handler)
            handler.send.assert_called_once_with({}, 403)
            get.assert_not_called()
            owner.return_value = True
            self.s.Handler.handle_request(handler)
            get.assert_called_once_with(refresh=True)
            handler.path = "/api/peak/balance"
            self.s.Handler.handle_request(handler)
            get.assert_called_with(refresh=False)

    def test_memory_requires_owner_and_resolves_the_bound_thread(self):
        s = self.s
        request = dict(op="memory-get", sid=self.tid, key=self.tid)
        self.assertFalse(s.phone_mac("", {}, request.copy())["ok"])
        with patch.object(s, "desktop_owner", return_value=True), patch.object(
            s, "bindings", return_value={self.tid: dict(sid=self.tid)}
        ), patch.object(s, "mac", side_effect=lambda data: data):
            result = s.phone_mac("", {}, request.copy())
            self.assertEqual(result["tid"], self.tid)
            self.assertNotIn("sid", result)
            self.assertFalse(s.phone_mac("", {}, dict(request, tid=""))["ok"])
            self.assertFalse(s.phone_mac("", {}, dict(request, sid=""))["ok"])

    def test_reject_invalid_memory_without_dispatch(self):
        for mode, tid, revision in [("default", "", "0-0"), ("unknown", self.tid, "0-0"),
                                    ("off", "unknown", "0-0"), ("off", self.tid, "")]:
            self.assertFalse(self.s.mac(dict(op="memory-set", key=self.tid, tid=tid,
                                            mode=mode, revision=revision))["ok"])
        self.assertFalse(self.s.mac(dict(op="start", key=self.tid, root="", path="", name="", memory="bad"))["ok"])
        self.assertNotIn("mac", self.s.commands)

    def test_mac_receipt_is_bound_and_heartbeat_cannot_steal_work(self):
        s = self.s
        user = dict(uid=1)
        payload = dict(op="start", key=self.tid, root="", path="", name="")
        submit = lambda: s.phone_mac("", user, {**payload, "async": "1"})
        self.assertTrue(submit()["pending"])
        self.assertEqual(s.agent(dict(heartbeat=True)), dict(ok=True))
        cmd = s.agent({})
        self.assertEqual(cmd["payload"], payload)
        self.assertFalse(s.mac_result(dict(uid=2), self.tid)["ok"])
        self.assertTrue(submit()["pending"])
        self.assertNotIn("key", s.agent({}))
        result = dict(ok=True, sid="new")
        s.agent(dict(key=cmd["key"], result=result))
        self.assertEqual(submit(), result)
        self.assertEqual(s.mac_result(user, self.tid), result)
        self.assertFalse(s.commands)

    def test_long_session_action_can_be_polled_but_not_replayed(self):
        s = self.s
        payload = ("fixture", {"uid": 1}, self.tid, "restore", self.tid, "")
        with patch.object(s, "action", return_value=dict(ok=True, sid="attached")) as execute:
            s.submit_action(*payload)
            self.assertEqual(s.mac_result({"uid":1}, self.tid), dict(ok=True, sid="attached"))
            self.assertEqual(s.submit_action(*payload), dict(ok=True, sid="attached"))
            self.assertFalse(s.submit_action(*payload[:3], "erase", self.tid, "bad")["ok"])
            execute.assert_called_once()

    def test_unclaimed_operation_expires_before_dispatch(self):
        s = self.s
        payload = dict(op="start", key=self.tid, root="", path="", name="")
        s.mac(payload, 1, True)
        with patch.object(s.time, "monotonic", return_value=s.seen+27):
            self.assertNotIn("key", s.agent({}))
            self.assertFalse(s.mac_result(dict(uid=1), self.tid)["ok"])

    def test_overlapping_status_queries_are_scoped_even_after_dispatch(self):
        from concurrent.futures import ThreadPoolExecutor
        import time, uuid
        s = self.s
        t, u, a, b = [str(uuid.uuid4()) for _ in range(4)]
        s.agent(dict(titles={t:"A", u:"B"}))
        mapping = {t:dict(sid=a,active=True), u:dict(sid=b,active=True)}
        def until(test):
            for _ in range(500):
                with s.lock:
                    if test():
                        return
                time.sleep(.002)
            self.fail("task registration timeout")
        with patch.object(s,"bindings",return_value=mapping), ThreadPoolExecutor(3) as pool:
            for dispatched in [False, True]:
                one = pool.submit(s.tasks, "user", [a])
                until(lambda: "tasks" in s.commands)
                if dispatched:
                    cmd = s.agent({})
                two = pool.submit(s.tasks, "user", [b])
                again = pool.submit(s.tasks, "user", [a])
                until(lambda: sum(c["waiters"] for c in s.commands.values()) == 3)
                if not dispatched:
                    cmd = s.agent({})
                self.assertEqual(len(s.commands), 2 if dispatched else 1)
                while "key" in cmd:
                    cmd = s.agent(dict(key=cmd["key"],result=dict(ok=True,now=1,
                        states={x:dict(status="running") for x in cmd["payload"]})))
                for fut,sid in [(one,a),(two,b),(again,a)]:
                    self.assertEqual(list(fut.result(2)["states"]), [sid])
                self.assertFalse(s.commands)

    def test_restore_only_selected_title(self):
        s = self.s
        self.assertFalse(s.action("fixture", "restore", "unknown")["ok"])
        with patch.object(s, "bindings", return_value={}):
            result = []
            t = threading.Thread(
                target=lambda: result.append(s.action("fixture", "restore", self.tid))
            )
            t.start()
            import time

            for _ in range(100):
                if self.tid in s.commands:
                    break
                time.sleep(0.01)
            job = s.agent({})
            self.assertEqual(job["id"], self.tid)
            self.assertNotIn("id", s.agent({}))
            s.agent(dict(key=job["key"], result=dict(ok=True, sid="new")))
            t.join(2)
            self.assertEqual(result, [dict(ok=True, sid="new")])

    def test_remove_keeps_title(self):
        s = self.s
        with (
            patch.object(
                s,
                "bindings",
                side_effect=[{self.tid: dict(active=True, sid="copy")}, {}, {}],
            ),
            patch.object(s, "call") as call,
        ):
            import json
            call.return_value = json.dumps(dict(session=dict(metadata=dict(codexSessionId=self.tid))))
            self.assertTrue(s.action("fixture", "remove", self.tid)["ok"])
            self.assertEqual(
                [x.args[1:] for x in call.call_args_list],
                [("sessions/copy",), ("sessions/copy/archive", "POST"), ("sessions/copy", "DELETE")],
            )
            self.assertEqual(s.titles, {self.tid: "Novel"})

    def test_delete_requires_fresh_confirmation_for_same_thread_and_user(self):
        s = self.s
        self.assertFalse(s.action("user", "erase", self.tid)["ok"])
        token = s.action("user", "erase-request", self.tid)["token"]
        self.assertEqual(s.commands, {})
        self.assertFalse(s.action("other", "erase", self.tid, token)["ok"])
        self.assertFalse(s.action("user", "erase", self.tid, "wrong")["ok"])
        with patch.object(s.time, "monotonic", return_value=s.seen + 100):
            self.assertFalse(s.action("user", "erase", self.tid, token)["ok"])
        s.titles[self.tid] = "changed"
        self.assertFalse(s.action("user", "erase", self.tid, token)["ok"])
        self.assertEqual(s.commands, {})

    def test_refused_native_delete_keeps_hub_copy_and_consumes_token(self):
        s = self.s
        token = s.action("user", "erase-request", self.tid)["token"]
        result = []
        with patch.object(s, "bindings", return_value={self.tid: dict(sid="copy", active=True)}), patch.object(s, "call") as call:
            t = threading.Thread(target=lambda: result.append(s.action("user", "erase", self.tid, token)))
            t.start()
            for _ in range(100):
                job = s.agent({})
                if "key" in job:
                    break
                s.time.sleep(.01)
            self.assertEqual(job["op"], "erase")
            s.agent(dict(key=job["key"], result=dict(ok=False)))
            t.join(2)
            self.assertEqual(result, [dict(ok=False)])
            self.assertFalse(s.action("user", "erase", self.tid, token)["ok"])
            call.assert_not_called()

    def test_archive_and_erase_cannot_share_confirmation(self):
        s = self.s
        s.sidebar = {"locations": {self.tid: {"hasFork": True}}}
        self.assertFalse(s.action("user", "erase-request", self.tid)["ok"])
        token = s.action("user", "archive-request", self.tid)["token"]
        self.assertFalse(s.action("user", "archive", self.tid, "wrong")["ok"])
        s.sidebar = None
        self.assertFalse(s.action("user", "erase", self.tid, token)["ok"])
        self.assertFalse(s.action("user", "archive-request", self.tid)["ok"])
        token = s.action("user", "erase-request", self.tid)["token"]
        s.sidebar = {"locations": {self.tid: {"hasFork": True}}}
        self.assertFalse(s.action("user", "archive", self.tid, token)["ok"])
        self.assertEqual(s.commands, {})

    def test_archive_needs_mac_ack_before_removing_the_bound_copy(self):
        s = self.s
        s.sidebar = {"locations": {self.tid: {"hasFork": True}}}
        row = {self.tid: dict(sid="copy", active=False)}
        for accepted in (False, True):
            with self.subTest(accepted=accepted), patch.object(
                s, "bindings", side_effect=[row, row, row, {}]
            ), patch.object(s, "call") as call:
                token = s.action("user", "archive-request", self.tid)["token"]
                results = []
                thread = threading.Thread(target=lambda: results.append(s.action("user", "archive", self.tid, token)))
                thread.start()
                for _ in range(100):
                    job = s.agent({})
                    if "key" in job:
                        break
                    s.time.sleep(.01)
                self.assertEqual((job["id"], job["op"]), (self.tid, "archive"))
                call.assert_not_called()
                s.agent(dict(key=job["key"], result=dict(ok=accepted)))
                thread.join(2)
                self.assertEqual(results, [dict(ok=accepted)])
                if accepted:
                    call.assert_called_once_with("user", "sessions/copy", "DELETE")
                else:
                    call.assert_not_called()
                self.assertFalse(s.action("user", "archive", self.tid, token)["ok"])

    def test_busy_session_cannot_be_removed(self):
        s = self.s
        with patch.object(s, "bindings", return_value={self.tid: dict(active=True, sid="copy")}), patch.object(s, "call") as call:
            call.return_value = '{"session":{"thinking":true}}'
            self.assertFalse(s.action("fixture", "remove", self.tid)["ok"])
            call.assert_called_once_with("fixture", "sessions/copy")

    def test_task_lookup_uses_only_active_authorized_bindings(self):
        s = self.s
        sid = "01000000-1111-2222-3333-444444444444"
        with patch.object(s, "bindings", return_value={self.tid: dict(sid=sid, active=True)}):
            self.assertFalse(s.tasks("fixture", [5])["ok"])
            self.assertEqual(s.tasks("fixture", [self.tid])["states"], {})
            result = []
            t = threading.Thread(target=lambda: result.append(s.tasks("fixture", [sid])))
            t.start()
            import time
            for _ in range(100):
                if "tasks" in s.commands:
                    break
                time.sleep(.005)
            call = s.agent({})
            self.assertEqual(call["payload"], [self.tid])
            self.assertEqual(call["op"], "tasks")
            states = {self.tid: dict(status="completed"), "other": dict(status="inProgress")}
            s.agent(dict(key=call["key"], result=dict(ok=True, now=100, states=states)))
            t.join(1)
            self.assertEqual(result, [dict(ok=True, now=100, states={sid: dict(status="completed")})])
            self.assertNotIn("tasks", s.commands)

    def test_questions_only_reach_active_authorized_threads(self):
        s = self.s
        sid = "01000000-1111-2222-3333-444444444444"
        other = "02000000-1111-2222-3333-444444444444"
        with patch.object(s, "bindings", return_value={self.tid: dict(sid=sid, active=True)}):
            self.assertFalse(s.tasks("user", {"questions": [sid], "extra": True})["ok"])
            actual = []
            t = threading.Thread(target=lambda: actual.append(s.tasks("user", {"questions": [sid, other]})))
            t.start()
            import time
            for _ in range(100):
                if "questions" in s.commands:
                    break
                time.sleep(.005)
            cmd = s.agent({})
            self.assertEqual(cmd["op"], "questions")
            self.assertEqual(cmd["payload"], [self.tid])
            row = dict(id="turn", status="inProgress", questionIds=["a"])
            s.agent(dict(key=cmd["key"], result=dict(ok=True, now=1, states={self.tid: row, other: row})))
            t.join(1)
            self.assertEqual(actual[0]["states"], {sid: row})

    def test_expired_heartbeat(self):
        self.s.seen -= 20
        self.assertFalse(self.s.online())
        self.s.agent({})
        self.assertTrue(self.s.online())

    def test_status_reports_projects_and_only_inactive_unlinked_copies(self):
        s = self.s
        projects = [dict(id="p", name="写作"), dict(id="empty", name="空项目")]
        s.agent(dict(titles={self.tid: "Novel"}, sidebar=dict(projects=projects, locations={self.tid: dict(projectId="p")})))

        def fixture(auth, ids):
            ids.extend(["linked", "removed", "new"])
            return {self.tid: dict(sid="linked", active=False), "old": dict(sid="removed", active=False),
                    "pending": dict(sid="new", active=True)}

        with patch.object(s, "bindings", side_effect=fixture):
            data = s.status("auth", None)
            self.assertEqual(data["projects"], projects)
            self.assertEqual(data["threads"][0]["projectId"], "p")
            self.assertEqual(data["hubSessionIds"], ["linked", "removed", "new"])
            self.assertEqual(data["unlinkedCopies"], ["removed"])
            s.seen = 0
            self.assertEqual(s.status("auth", None)["unlinkedCopies"], [])


if __name__ == "__main__":
    unittest.main()
