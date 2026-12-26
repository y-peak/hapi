"""Private HTTPS reverse proxy backend. No raw thread bodies in this index."""

import base64
from voice_stream import VoiceStream
from balance import BalanceCache
from preview import PreviewRelay
from remote import DesktopRelay
import hmac
import hashlib
import json
import os
import pathlib
import re
import shutil
import sqlite3
import sys
import threading
import time
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

P = pathlib.Path
root = P.cwd()
desktop = DesktopRelay()
balance = BalanceCache()
owner_file = P("/var/lib/peak-hapi/owner-id.json")


def desktop_owner(claims):
    """Only evaluate a token already checked by the local Hub auth middleware."""
    try:
        owner = json.loads(owner_file.read_text())["ownerId"]
        return (claims.get("ns") == "default" and type(owner) is int and owner > 0
                and type(claims.get("uid")) is int and claims["uid"] == owner)
    except (ValueError, KeyError, OSError, TypeError):
        return False



stream = VoiceStream(root / "voice")
index = root / "titles.json"
secret = (root / "worker.key").read_text().strip()
titles = json.loads(index.read_text()) if index.exists() else {}
sidebar = None
seen = 0
lock = threading.RLock()
dispatch = threading.Condition(lock)


def wake_worker():
    with dispatch:
        dispatch.notify()


previews = PreviewRelay(wake_worker)
commands = {}
confirmations = {}
recent_requests = {}
operations = {}


def prune_operations():
    """Under lock. Retain receipts across HTTP disconnects. Never replay a write."""
    now = time.monotonic()
    for key, (created, slot, cmd) in list(operations.items()):
        if not cmd["event"].is_set() and now - created > (120 if cmd["sent"] else 25):
            cmd["result"] = dict(ok=False, error="未确认执行结果，请刷新核对" if cmd["sent"] else "Mac 未接收操作")
            cmd["event"].set()
        if slot is not None and cmd["event"].is_set() and commands.get(slot) is cmd:
            del commands[slot]
        if now - created > 300:
            del operations[key]


def receipt(cmd, timeout):
    if cmd["event"].wait(timeout):
        return cmd["result"]
    return dict(ok=False, pending=True, error="Mac 仍在处理，请稍后刷新")


def mac_result(claims, key):
    with lock:
        prune_operations()
        entry = operations.get((claims.get("uid"), key))
        if not entry or (entry[2].get("owner_only") and not desktop_owner(claims)):
            return dict(ok=False, error="未找到操作，请刷新核对")
        cmd = entry[2]
    return receipt(cmd, 7)

hub = "http://127.0.0.1:3006/api/"
release = P("/opt/peak-hapi/releases")


database = "file:/var/lib/peak-hapi/hapi.db?mode=ro"
retired_file = root / "retired-views.json"
retired = set(json.loads(retired_file.read_text())) if retired_file.exists() else set()


def bindings(auth, session_ids=None, sessions=None):
    if sessions is None:
        sessions = json.loads(call(auth, "sessions"))["sessions"]
    states = {s["id"]: s["active"] for s in sessions}
    with sqlite3.connect(database, uri=True) as db:
        rows = db.execute("""SELECT json_extract(metadata,'$.codexSessionId'), id,
          json_extract(metadata,'$.conversationHistoryDiverged'),
          json_extract(metadata,'$.codexRuntime.state')
          FROM sessions WHERE namespace='default' AND json_valid(metadata)
          AND json_extract(metadata,'$.codexRuntime.kind')='attached'
          ORDER BY created_at DESC, updated_at DESC""").fetchall()
    with lock:
        selected = {}
        replaced = set()
        for tid, sid, diverged, state in rows:
            if not tid or sid not in states or sid in retired:
                continue
            active = states[sid]
            frozen = not active and diverged == 1 and state == "history-changed"
            # A confirmed newer live attachment supersedes the frozen view.
            # Remember it even after the replacement is later unsynced.
            if frozen and selected.get(tid, {}).get("active"):
                replaced.add(sid)
                continue
            if tid not in selected or (active and not selected[tid]["active"]):
                selected[tid] = dict(sid=sid, active=active, frozen=frozen)
        if replaced:
            tmp = retired_file.with_suffix(".tmp")
            tmp.write_text(json.dumps(sorted(retired | replaced)))
            tmp.replace(retired_file)
            retired.update(replaced)
        if session_ids is not None:
            session_ids.extend(sid for sid in states if sid not in retired)
        return selected


def check_repair(auth, tid, row, sid):
    if not row or row["sid"] != sid or row["active"] or not row.get("frozen"):
        return "连接已变化，请刷新列表"
    session = json.loads(call(auth, "sessions/" + sid))["session"]
    meta = session.get("metadata") or {}
    if (session["active"] or meta.get("codexSessionId") != tid
            or meta.get("conversationHistoryDiverged") is not True):
        return "连接已变化，请刷新列表"
    if session.get("thinking") or session.get("attachedJob") or session.get("pendingRequestsCount"):
        return "会话仍有任务或待处理请求，暂不能修复"


def has_old_queue(sid):
    # A queued Hub message may already be executing natively when the view froze.
    # Leave that queue on the old ID. Never copy its inputs into the new one.
    with sqlite3.connect(database, uri=True) as db:
        return db.execute("""SELECT 1 FROM messages WHERE session_id=? AND invoked_at IS NULL
                             AND local_id IS NOT NULL LIMIT 1""", (sid,)).fetchone() is not None


def status(auth, update):
    # The phone can retain removed summaries after a missed session-deleted event.
    # Use the same authorized snapshot as the active flags to reconcile the list.
    session_ids = []
    ids = bindings(auth, session_ids)
    with lock:
        layout = sidebar or {}
        placements = layout.get("locations", {})
        live = online()
        return dict(
            online=live, update=update, sections=layout.get("sections", []),
            projects=layout.get("projects", []), hubSessionIds=session_ids,
            unlinkedCopies=[v["sid"] for tid, v in ids.items()
                            if live and sidebar is not None and tid not in titles and not v["active"]],
            threads=[dict(id=k, title=v, **ids.get(k, {}), **placements.get(k, {}))
                     for k, v in titles.items()],
        )


def online():
    return time.monotonic() - seen < 17 and seen != 0


def agent(data):
    global titles, seen, sidebar
    if "canReload" in data:
        # A maintenance check is never a heartbeat or a command consumer.
        sid = str(uuid.UUID(data["canReload"]))
        return dict(ok=True, idle=not has_old_queue(sid))
    with lock:
        if data.get("heartbeat") is True:
            seen = time.monotonic()
            return dict(ok=True)
        if "titles" in data:
            sidebar = data.get("sidebar")
            new = {str(uuid.UUID(k)): str(v)[:100] for k, v in data["titles"].items()}
            if list(new.items()) != list(titles.items()):
                tmp = index.with_suffix(".tmp")
                tmp.write_text(json.dumps(new, ensure_ascii=False))
                tmp.replace(index)
                titles = new
        seen = time.monotonic()
        # Acknowledge the preceding job before dispatching any queued work.
        for cmd in commands.values():
            if cmd["key"] == data.get("key"):
                cmd["result"] = data["result"]
                cmd["event"].set()
                break
        prune_operations()
        if data.get("resultOnly") is True:
            return dict(ok=True)
        wait = data.get("waitMs", 0)
        if type(wait) is int and wait > 0:
            dispatch.wait_for(lambda: any(not c["sent"] for c in commands.values())
                              or previews.ready(), min(wait, 4500) / 1000)
            prune_operations()
        for tid, cmd in commands.items():
            if not cmd["sent"]:
                cmd["sent"] = True
                return dict(id=tid, key=cmd["key"], op=cmd["op"], payload=cmd.get("payload"))
        return dict(index=index.exists() and sidebar is not None)


def call(auth, path, method="GET"):
    req = urllib.request.Request(
        hub + path, method=method, headers={"Authorization": auth}
    )
    with urllib.request.urlopen(req, timeout=7) as response:
        return response.read()


quota_cache = None
quota_expiry = 0.0


def quota():
    """Share a pending read across clients. No quota data is written to disk."""
    global quota_cache, quota_expiry
    with lock:
        if not online():
            return dict(ok=False)
        if quota_cache and time.monotonic() < quota_expiry:
            return quota_cache
        cmd = commands.get("quota")
        if cmd is None:
            cmd = dict(op="quota", key=uuid.uuid4().hex, event=threading.Event(), sent=False)
            commands["quota"] = cmd
            dispatch.notify()
    ready = cmd["event"].wait(17)
    with lock:
        if commands.get("quota") is cmd:
            commands.pop("quota")
            result = cmd.get("result") if ready else None
            if result and result.get("ok") and result.get("windows"):
                quota_cache = result
                quota_expiry = time.monotonic() + 55
            else:
                quota_cache = dict(ok=False)
                quota_expiry = time.monotonic() + 8
        return quota_cache or dict(ok=False)


def visible_quota(claims):
    # Never mutate the shared quota cache when filtering a non-owner response.
    data = quota()
    if not desktop_owner(claims):
        return {k: v for k, v in data.items() if k in ("ok", "fetched", "windows")}
    return data


DELAY_SECONDS = 15


def receipt_time(db):
    # The pinned Hub stamps created_at on insert. Later builds store received_at separately.
    fields = {row[1] for row in db.execute("PRAGMA table_info(messages)")}
    return "coalesce(received_at,created_at)" if "received_at" in fields else "created_at"


def queue_stats(sids):
    ids = list(dict.fromkeys(sids))
    if not ids:
        return {}
    try:
        with sqlite3.connect(database, uri=True, timeout=.4) as db:
            # The planner otherwise prefers the much larger local_id index.
            indexed = "INDEXED BY idx_messages_immediate_queued" if db.execute(
                "SELECT 1 FROM sqlite_master WHERE type='index' AND name='idx_messages_immediate_queued'"
            ).fetchone() else ""
            stamp = receipt_time(db)
            now = int(time.time()*1000)
            result = {sid: dict(count=0, oldestSec=None) for sid in ids}
            for sid, count, first in db.execute(f"""SELECT session_id, count(*), min({stamp})
                    FROM messages {indexed} WHERE session_id IN ({','.join('?' for _ in ids)})
                    AND invoked_at IS NULL AND local_id IS NOT NULL AND scheduled_at IS NULL
                    AND delivery_state='queued' GROUP BY session_id""", ids):
                result[sid] = dict(count=count, oldestSec=max(0, (now-first)//1000) if first else None)
            return result
    except sqlite3.Error:
        # Missing data is distinct from an empty queue.
        return {}


def delivery_rows(sid, ids):
    now = int(time.time()*1000)
    with sqlite3.connect(database, uri=True, timeout=.4) as db:
        stamp = receipt_time(db)
        rows = db.execute(f"""SELECT local_id, {stamp}, invoked_at, delivery_state FROM messages
                          WHERE session_id=? AND local_id IN ({','.join('?' for _ in ids)})
                          AND scheduled_at IS NULL""", [sid, *ids])
        return {key: dict(stage="invoked" if called is not None else "hub" if state == "queued" else "unknown",
                          at=at, invokedAt=called, ageSec=max(0, (now-at)//1000)) for key, at, called, state in rows}


def query_delivery(tid, sid, ids, probe):
    with lock:
        if not online() or sum(c["op"] == "delivery" for c in commands.values()) >= 8:
            return {}
        key = uuid.uuid4().hex
        cmd = dict(op="delivery", key=key, event=threading.Event(), sent=False,
                   payload=dict(tid=tid, sid=sid, ids=ids, probe=probe))
        commands[key] = cmd
        dispatch.notify()
    try:
        if cmd["event"].wait(4 if probe else 2) and cmd["result"].get("ok"):
            return cmd["result"]
        return {}
    finally:
        with lock:
            commands.pop(key, None)


def delivery(auth, payload):
    """Read receipts only. No write, replay or inference of invocation from queue removal."""
    if not isinstance(payload, dict):
        return dict(ok=False)
    sid, ids = payload.get("sid"), payload.get("ids")
    if (not isinstance(sid, str) or not re.fullmatch("[a-f0-9-]{36}", sid)
            or not isinstance(ids, list) or not 1 <= len(ids) <= 32 or not all(
                isinstance(key, str) and re.fullmatch("[a-zA-Z0-9_.:-]{1,160}", key) for key in ids)):
        return dict(ok=False)
    allowed = bindings(auth)
    with lock:
        tid = next((t for t, b in allowed.items() if b["sid"] == sid and t in titles
                    and not b["frozen"] and sid not in retired), None)
        if not tid:
            return dict(ok=False)
        active = allowed[tid]["active"]
    try:
        rows = delivery_rows(sid, ids)
        pending = [k for k, r in rows.items() if r["stage"] == "hub"]
        report = {}
        if active and pending and online():
            probe = any(rows[key]["ageSec"] >= DELAY_SECONDS for key in pending)
            report = query_delivery(tid, sid, pending, probe)
            # A native commit or user cancellation during the Mac read wins.
            rows = delivery_rows(sid, ids)
    except sqlite3.Error:
        return dict(ok=False)
    with lock:
        if sid in retired or tid not in titles:
            return dict(ok=False)
    health = dict(agent="online" if online() else "offline", bridge="online" if active else "offline")
    for key in ("bridge", "codex", "workspace"):
        value = report.get("health", {}).get(key)
        if value in ("online", "offline", "ok", "timeout", "denied", "missing", "unknown", "unavailable"):
            health[key] = value
    since = report.get("activeSince")
    for key, row in rows.items():
        at = row.pop("at")
        # A turn begun after receipt may be this very message. Only its commit can tell.
        previous = isinstance(since, (int, float)) and 0 < since*1000 < at
        if row["stage"] == "hub" and key in report.get("received", []):
            row["stage"] = "waiting" if previous else "mac"
        row["delayed"] = (row["stage"] in ("hub", "mac") and not previous and row["ageSec"] >= DELAY_SECONDS)
    return dict(ok=True, health=health, messages=rows)


def monitor_status(auth):
    sessions = json.loads(call(auth, "sessions"))["sessions"]
    selected = bindings(auth, sessions=sessions)
    summaries = {s["id"]: s for s in sessions}
    health = dict(load=round(os.getloadavg()[0], 1), cores=os.cpu_count(),
                  disk=shutil.disk_usage(root).free // 2**30)
    with lock:
        if not online():
            return dict(ok=False, offline=True, hub=health)
        if "monitor" in commands:
            return dict(ok=False, loading=True)
        mapping = {tid: b["sid"] for tid, b in selected.items() if tid in titles and not b["frozen"]}
        payload = {t: bool(summaries[s]["thinking"] and "input" in (summaries[s].get("pendingRequestKinds") or []))
                   for t, s in mapping.items()}
        cmd = dict(op="monitor", key=uuid.uuid4().hex, event=threading.Event(), sent=False, payload=payload)
        commands["monitor"] = cmd
        dispatch.notify()
    try:
        if not cmd["event"].wait(10):
            return dict(ok=False)
        result = cmd["result"]
        if not result.get("ok"):
            return dict(ok=False, loading=result.get("loading", False))
        queues = queue_stats(mapping.values())
        with lock:
            layout = sidebar or {}
            projects = {p["id"]: p["name"] for p in layout.get("projects", [])}
            rows = []
            for tid, sid in mapping.items():
                if tid not in titles or sid in retired:
                    continue
                s = summaries[sid]
                report = result["reports"].get(tid, {})
                latest = report.get("latest") or {}
                active = s["active"] and s["thinking"]
                current = result.get("questions", {}).get(tid, {}).get("questionIds", [])
                requests = s.get("pendingRequests") or []
                pending = [r for r in requests if r.get("kind") == "input" and (
                    not r["id"].startswith("codex-async-question:") or r["id"] in current)]
                permission = [r for r in requests if r.get("kind") == "permission"]
                since = min((r["since"] for r in permission or pending if r.get("since")), default=None)
                project = layout.get("locations", {}).get(tid, {}).get("projectId")
                state = ("offline" if not s["active"] else "permission" if permission else
                         "question" if pending and active else "tool" if active and latest.get("working")
                         else "running" if active else "idle")
                rows.append(dict(sid=sid, title=titles[tid], project=projects.get(project, "未分组"),
                                 state=state, report=report, process=result.get("processes", {}).get(tid),
                                 queued=queues.get(sid, {}).get("count"), oldestSec=queues.get(sid, {}).get("oldestSec"),
                                 workspace=result.get("workspaces", {}).get(tid), since=since))
            return dict(ok=True, at=result["at"], sessions=rows, hub=health,
                        mac=dict(agent="online", codex=result.get("codex", "unknown"),
                                 **{k: result[k] for k in ("load", "cores", "disk")}))
    finally:
        with lock:
            commands.pop("monitor", None)


def tasks(auth, ids):
    op = "tasks"
    if isinstance(ids, dict) and set(ids) == {"questions"}:
        op = "questions"
        ids = ids["questions"]
    if not isinstance(ids, list) or not 1 <= len(ids) <= 16 or not all(
            isinstance(sid, str) and re.fullmatch("[a-f0-9-]{36}", sid) for sid in ids):
        return dict(ok=False)
    selected = bindings(auth)
    with lock:
        mapping = {tid: v["sid"] for tid, v in selected.items()
                   if tid in titles and v["active"] and v["sid"] in ids}
        if not mapping:
            return dict(ok=True, states={})
        if not online():
            return dict(ok=False, offline=True)
        # Coalesce before dispatch. Once sent, join only a covering batch.
        # Each waiter filters the result through its own authorized binding.
        for slot, cmd in commands.items():
            if cmd["op"] != op or cmd["event"].is_set():
                continue
            union = list(dict.fromkeys([*cmd["payload"], *mapping]))
            if set(mapping).issubset(cmd["payload"]):
                break
            if not cmd["sent"] and len(union) <= 16:
                cmd["payload"] = union
                break
        else:
            if sum(c["op"] == op for c in commands.values()) >= 16:
                return dict(ok=False, busy=True)
            slot = op if op not in commands else op + "-" + uuid.uuid4().hex
            cmd = dict(op=op, key=uuid.uuid4().hex, event=threading.Event(),
                       sent=False, payload=list(mapping), waiters=0)
            commands[slot] = cmd
            dispatch.notify()
        cmd["waiters"] += 1
    try:
        if not cmd["event"].wait(12) or not cmd["result"].get("ok"):
            return dict(ok=False)
        result = cmd["result"]
        return dict(ok=True, now=result["now"],
                    states={mapping[t]: v for t, v in result["states"].items() if t in mapping})
    finally:
        with lock:
            cmd["waiters"] -= 1
            if not cmd["waiters"]:
                commands.pop(slot, None)


MEMORY_MODES = ("all", "read", "write", "off", "default")


def phone_mac(auth, claims, payload):
    if not isinstance(payload, dict):
        return dict(ok=False, error="无效请求")
    if payload.get("op") in ("memory-get", "memory-set") or "memory" in payload:
        if not desktop_owner(claims):
            return dict(ok=False, error="请使用 Hub 主账号")
        if "sid" in payload:
            if "tid" in payload or not re.fullmatch("[0-9a-f-]{36}", str(payload["sid"])):
                return dict(ok=False, error="无效会话")
            sid = payload.pop("sid")
            matches = [tid for tid, row in bindings(auth).items() if row["sid"] == sid]
            if len(matches) != 1:
                return dict(ok=False, error="未关联 Mac 原会话，请先恢复同步")
            payload["tid"] = matches[0]
    if payload.pop("async", None) == "1":
        return mac(payload, claims.get("uid"), asynchronous=True)
    return mac(payload)


def mac(payload, uid=None, asynchronous=False):
    if (not isinstance(payload, dict) or not all(isinstance(v, str) for v in payload.values())
            or not re.fullmatch("[0-9a-f-]{36}", payload.get("key", ""))):
        return dict(ok=False, error="无效请求")
    slot = "memory-read" if payload.get("op") == "memory-get" else "mac"
    with lock:
        if payload.get("op") in ("memory-get", "memory-set"):
            writing = payload["op"] == "memory-set"
            fields = {"op", "key", "tid"} | ({"mode", "revision"} if writing else set())
            if (set(payload) != fields or (payload["tid"] and payload["tid"] not in titles)
                    or (writing and (payload["mode"] not in MEMORY_MODES
                        or (not payload["tid"] and payload["mode"] == "default")
                        or not re.fullmatch(r"[0-9]{1,18}-[0-9]{1,18}", payload["revision"])))):
                return dict(ok=False, error="请刷新会话和记忆设置")
        elif payload.get("op") in ("rename", "move", "create-section", "fork"):
            if (set(payload) != {"op", "key", "tid", "value", "from"}
                    or payload["tid"] not in titles or payload["tid"] in commands
                    or len(payload["value"]) > 80):
                return dict(ok=False, error="会话已变更或请求无效")
        elif (set(payload) != ({"op", "root", "path", "name", "key"} |
                ({"memory"} if payload.get("op") == "start" and payload.get("memory") in MEMORY_MODES else set()))
              or payload["op"] not in ("list", "folder", "project", "start")):
            return dict(ok=False, error="无效请求")
        prune_operations()
        identity = (uid, payload["key"])
        if identity in operations:
            existing = operations[identity][2]
            if existing.get("payload") != payload:
                return dict(ok=False, error="请求编号冲突")
            return receipt(existing, 0)
        if not online() or slot in commands:
            return dict(ok=False, error="Mac 正忙，请稍后重试" if online() else "Mac 离线")
        if payload["op"] not in ("list", "memory-get"):
            now = time.monotonic()
            for key, at in list(recent_requests.items()):
                if now - at > 300:
                    recent_requests.pop(key)
            if payload["key"] in recent_requests:
                return dict(ok=False, error="请求已提交，请刷新列表")
            recent_requests[payload["key"]] = now
        cmd = dict(op="mac", key=uuid.uuid4().hex, event=threading.Event(), sent=False, payload=payload)
        cmd["owner_only"] = payload["op"].startswith("memory-") or "memory" in payload
        operations[identity] = (time.monotonic(), slot, cmd)
        commands[slot] = cmd
        dispatch.notify()
    return receipt(cmd, 0 if asynchronous else 23)


def submit_action(auth, claims, key, op, tid, token):
    """Run long Mac/Hub operations outside the proxy request deadline."""
    if not re.fullmatch("[a-f0-9-]{36}", key):
        return dict(ok=False, error="无效的操作编号")
    identity = (claims.get("uid"), key)
    fingerprint = (op, tid, hashlib.sha256(str(token).encode()).digest())
    with lock:
        prune_operations()
        if identity in operations:
            existing = operations[identity][2]
            if existing.get("fingerprint") != fingerprint:
                return dict(ok=False, error="请求编号冲突")
            return receipt(existing, 0)
        if sum(not c["event"].is_set() for _, _, c in operations.values()) >= 16:
            return dict(ok=False, error="请等待当前操作完成")
        cmd = dict(sent=True, event=threading.Event(), fingerprint=fingerprint)
        operations[identity] = (time.monotonic(), None, cmd)

    def execute():
        try:
            result = action(auth, op, tid, token, background=True)
        except Exception as exc:
            print("session action", type(exc).__name__, flush=True)
            result = dict(ok=False, error="未确认操作结果，请刷新核对")
        with lock:
            cmd["result"] = result
            cmd["event"].set()

    threading.Thread(target=execute, daemon=True, name="peak-action").start()
    return receipt(cmd, 0)


def action(auth, op, tid, token="", *, background=False):
    requester = hashlib.sha256(auth.encode()).digest()
    with lock:
        for key, entry in list(confirmations.items()):
            if entry[2] < time.monotonic():
                confirmations.pop(key)
        if (tid not in titles or tid in commands
                or commands.get("mac", {}).get("payload", {}).get("tid") == tid):
            return dict(ok=False, error="会话不存在或正在处理")
        native = op in ("erase", "archive")
        if native or op in ("erase-request", "archive-request"):
            mode = op.removesuffix("-request")
            parent = (sidebar or {}).get("locations", {}).get(tid, {}).get("hasFork", False)
            if parent and mode == "erase":
                return dict(ok=False, error="有分支在使用原记录，不能永久删除。请移除同步或更新后选择归档")
            if not parent and mode == "archive":
                return dict(ok=False, error="分支状态已变化，请刷新后重新选择")
        if op in ("erase-request", "archive-request"):
            if not online():
                return dict(ok=False, error="请在 Mac 上线后操作")
            nonce = uuid.uuid4().hex
            confirmations[tid] = (requester, nonce, time.monotonic() + 90, titles[tid], mode)
            return dict(ok=True, token=nonce)
        if native:
            expected = confirmations.get(tid)
            if (not expected or expected[0] != requester or not isinstance(token, str)
                    or not hmac.compare_digest(expected[1], token)
                    or expected[2] < time.monotonic() or titles[tid] != expected[3] or expected[4] != op):
                return dict(ok=False, error="确认已失效，请重新选择会话")
            confirmations.pop(tid)
        cmd = dict(op=op, key=uuid.uuid4().hex, event=threading.Event(), sent=native or op in ("remove", "repair"))
        commands[tid] = cmd
        dispatch.notify()
    try:
        row = bindings(auth).get(tid)
        if op == "repair":
            problem = check_repair(auth, tid, row, token)
            if problem:
                return dict(ok=False, error=problem)
            if not online():
                return dict(ok=False, error="Mac 当前离线")
            old_queue = has_old_queue(token)
            with lock:
                cmd.update(payload={"sid": token}, sent=False)
                dispatch.notify()
        if op == "remove" and row and row["active"]:
            snapshot = json.loads(call(auth, "sessions/" + row["sid"]))["session"]
            if (snapshot.get("thinking") or snapshot.get("pendingRequestsCount") or snapshot.get("attachedJob")
                    or snapshot.get("metadata", {}).get("codexSessionId") != tid):
                return dict(ok=False, error="会话正在工作或绑定已变更，请刷新后重试")
        if native:
            if not online():
                return dict(ok=False, error="Mac 当前离线")
            with lock:
                cmd["sent"] = False
                dispatch.notify()
            if not cmd["event"].wait(80 if background else 23):
                return dict(ok=False, error="Mac 未确认，请刷新检查会话")
            if not cmd["result"].get("ok"):
                return cmd["result"]
        if native or op == "remove":
            if row:
                path = "sessions/" + row["sid"]
                if native:
                    # Native removal may have disconnected the bridge already.
                    current = bindings(auth).get(tid)
                    if not current:
                        return dict(ok=True)
                    if current["sid"] != row["sid"]:
                        return dict(ok=False, error="Mac 操作已完成，服务器绑定已更换，请刷新")
                    row = current
                if row["active"]:
                    call(auth, path + "/archive", "POST")
                for _ in range(20):
                    if not bindings(auth).get(tid, {}).get("active"):
                        break
                    time.sleep(0.2)
                call(auth, path, "DELETE")
            return dict(ok=tid not in bindings(auth))
        if not online():
            return dict(ok=False, error="Mac 当前离线")
        # The background job survives HTTP disconnects; legacy inline callers have a 40s proxy deadline.
        if not cmd["event"].wait(85 if background else 30 if op == "repair" else 23):
            return dict(ok=False, error="等待 Mac 超时，请稍后刷新")
        if op == "repair" and cmd["result"].get("ok"):
            current = bindings(auth).get(tid)
            if not current or not current["active"] or current["sid"] != cmd["result"].get("sid") or current["sid"] == token:
                return dict(ok=False, error="未确认新连接，请刷新检查")
            if old_queue:
                return dict(cmd["result"], oldQueue=True)
        return cmd["result"]
    finally:
        with lock:
            commands.pop(tid, None)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, data, status=200):
        body = json.dumps(data).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def video_request(self):
        n = int(self.headers.get("Content-Length", 0))
        if not 0 < n <= 1024:
            return self.send({}, 400)
        data = json.loads(self.rfile.read(n))
        if not isinstance(data, dict):
            return self.send({}, 400)
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Accel-Buffering", "no")
        self.end_headers()
        self.connection.settimeout(3)
        for frame in desktop.video_stream(data):
            body = json.dumps(frame, separators=(",", ":")).encode()
            self.wfile.write(len(body).to_bytes(4, "big") + body)
        self.wfile.write(bytes(4))

    def desktop_request(self, mac=False, owner=False):
        try:
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= (1000000 if mac else 145000):
                raise ValueError()
            data = json.loads(self.rfile.read(size))
            if not isinstance(data, dict):
                raise ValueError()
            return self.send(desktop.mac(data) if mac else desktop.phone(data, owner=owner))
        except (ValueError, TypeError, KeyError):
            return self.send({}, 400)

    def voice_request(self, auth, mac=False):
        try:
            n = int(self.headers.get("Content-Length", 0))
            if not 0 < n <= 750000:
                raise ValueError()
            data = json.loads(self.rfile.read(n))
            if not mac and data.get("op") == "chunk":
                config = json.loads(call(auth, "voice/transcription/credentials"))["openaiCompatible"]
                if config.get("baseUrl") != "http://127.0.0.1:18752/v1" or config.get("model") not in ("qwen3-asr-1.7b", "sensevoice-small"):
                    return self.send({}, 409)
            return self.send(stream.handle(data, auth, mac))
        except (ValueError, TypeError, KeyError):
            return self.send({}, 400)

    def preview_request(self, auth, claims):
        if not desktop_owner(claims):
            return self.send({}, 403)
        try:
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= 8192:
                raise ValueError()
            req = json.loads(self.rfile.read(size))
            sid, kind, ref = req["sid"], req["kind"], req["ref"]
            if (kind not in ("image", "html") or not isinstance(ref, str) or not 0 < len(ref) <= 2048
                    or kind == "image" and not re.fullmatch("[0-9a-f]{64}", ref)):
                raise ValueError()
        except (ValueError, KeyError, TypeError):
            return self.send({}, 400)
        matches = bindings(auth)
        with lock:
            tid = next((t for t, b in matches.items() if b["sid"] == sid and not b["frozen"]
                        and t in titles and sid not in retired), None)
            if not tid:
                return self.send({}, 404)
            if not online():
                return self.send({}, 503)
        data = previews.request(tid, kind, ref)
        if not data:
            return self.send({}, 504)
        with lock:
            if tid not in titles or sid in retired:
                return self.send({}, 404)
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_request(self):
        path = self.path
        auth = self.headers.get("Authorization", "")
        if path == "/api/peak/desktop/mac" and self.command == "POST":
            if not hmac.compare_digest(auth, "Bearer " + secret):
                return self.send({}, 403)
            return self.desktop_request(mac=True)
        if path == "/api/peak/voice/mac" and self.command == "POST":
            if not hmac.compare_digest(auth, "Bearer " + secret):
                return self.send({}, 403)
            return self.voice_request(auth, mac=True)
        transfer = re.fullmatch(r"/api/peak/preview/mac/([0-9a-f]{32})/([0-9]{1,8})/([01])", path)
        if transfer and self.command == "POST":
            if not hmac.compare_digest(auth, "Bearer " + secret):
                return self.send({}, 403)
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= 1048576:
                return self.send({}, 400)
            key, offset, last = transfer.groups()
            ok = previews.accept(key, int(offset), last == "1", self.rfile.read(size))
            return self.send(dict(ok=ok))
        if path == "/api/peak/worker" and self.command == "POST":
            if not hmac.compare_digest(auth, "Bearer " + secret):
                return self.send({}, 403)
            n = int(self.headers.get("Content-Length", 0))
            if not 0 < n <= 2097152:
                return self.send({}, 400)
            reply = agent(json.loads(self.rfile.read(n)))
            if reply.get("ok"):
                return self.send(reply)
            reply["longPoll"] = True
            jobs = previews.take()
            if jobs:
                reply["previews"] = jobs
            return self.send(reply)
        try:
            call(auth, "machines")
            claims = json.loads(base64.urlsafe_b64decode(auth.split(".")[1] + "==="))
            if claims["ns"] != "default":
                raise ValueError()
        except Exception:
            return self.send({}, 401)
        if self.command == "POST" and path == "/api/peak/preview":
            return self.preview_request(auth, claims)
        if self.command == "POST" and path == "/api/peak/delivery":
            if not desktop_owner(claims):
                return self.send({}, 403)
            n = int(self.headers.get("Content-Length", 0))
            if not 0 < n <= 8192:
                return self.send({}, 400)
            try:
                payload = json.loads(self.rfile.read(n))
            except ValueError:
                return self.send({}, 400)
            return self.send(delivery(auth, payload))
        if self.command == "GET" and path == "/api/peak/monitor":
            if not desktop_owner(claims):
                return self.send({}, 403)
            return self.send(monitor_status(auth))
        if self.command == "GET" and path in ("/api/peak/balance", "/api/peak/balance/refresh"):
            if not desktop_owner(claims):
                return self.send({}, 403)
            return self.send(balance.get(refresh=path.endswith("/refresh")))
        if path in ("/api/peak/desktop", "/api/peak/desktop/video") and self.command == "POST":
            if not desktop_owner(claims):
                return self.send({}, 403)
            return self.video_request() if path.endswith("/video") else self.desktop_request(owner=True)
        if path == "/api/peak/voice" and self.command == "POST":
            return self.voice_request(auth)
        if self.command == "GET":
            manifest = release / "latest.json"
            update = json.loads(manifest.read_text()) if manifest.exists() else None
            if path == "/api/peak/quota":
                return self.send(visible_quota(claims))
            if path == "/api/peak/status":
                return self.send(status(auth, update))
            if update and path == "/api/peak/apk/" + str(update["code"]):
                with (release / (str(update["code"]) + ".apk")).open("rb") as f:
                    self.send_response(200)
                    self.send_header(
                        "Content-Type", "application/vnd.android.package-archive"
                    )
                    self.send_header(
                        "Content-Length", str(os.fstat(f.fileno()).st_size)
                    )
                    self.end_headers()
                    shutil.copyfileobj(f, self.wfile)
                return
        if path == "/api/peak/tasks" and self.command == "POST":
            n = int(self.headers.get("Content-Length", 0))
            if not 0 < n <= 1024:
                return self.send({}, 400)
            return self.send(tasks(auth, json.loads(self.rfile.read(n))))
        if path == "/api/peak/mac/result" and self.command == "POST":
            n = int(self.headers.get("Content-Length", 0))
            if n != 36:
                return self.send({}, 400)
            return self.send(mac_result(claims, self.rfile.read(n).decode("ascii")))
        if path == "/api/peak/mac" and self.command == "POST":
            n = int(self.headers.get("Content-Length", 0))
            if not 0 < n <= 8192:
                return self.send({}, 400)
            return self.send(phone_mac(auth, claims, json.loads(self.rfile.read(n))))
        match = re.fullmatch("/api/peak/(restore|repair|remove|release|erase-request|erase|archive-request|archive)/([a-f0-9-]{36})", path)
        if match and self.command == "POST":
            token = ""
            if match.group(1) in ("erase", "archive", "repair"):
                n = int(self.headers.get("Content-Length", 0))
                if not 0 < n <= 256:
                    return self.send({}, 400)
                token = json.loads(self.rfile.read(n)).get("sid" if match.group(1) == "repair" else "token")
            key = self.headers.get("X-Peak-Operation")
            if key and not match.group(1).endswith("-request"):
                return self.send(submit_action(auth, claims, key, *match.groups(), token))
            return self.send(action(auth, *match.groups(), token))
        self.send({}, 404)

    def do_GET(self):
        try:
            self.handle_request()
        except (BrokenPipeError, ConnectionResetError):
            return
        except Exception as exc:
            print("peak request failed", type(exc).__name__, flush=True)
            try:
                self.send(dict(ok=False, error="服务暂忙，请刷新后重试"), 503)
            except (BrokenPipeError, ConnectionResetError):
                pass

    do_POST = do_GET


if __name__ == "__main__":
    media = "--desktop" in sys.argv
    threading.Thread(target=desktop.sweep if media else stream.sweep, daemon=True).start()
    class RoutedHandler(Handler):
        def handle_request(self):
            if self.path.startswith("/api/peak/desktop") != media:
                return self.send({}, 404)
            super().handle_request()
    ThreadingHTTPServer(("127.0.0.1", 3017 if media else 3016), RoutedHandler).serve_forever()
