"""Mac-only bridge. Workspace selections are validated against local roots."""

import json
import threading
from contextlib import nullcontext
from concurrent.futures import ThreadPoolExecutor
import reconnect
import delivery
from mac_workspace import workspace
from memory_policy import prepare
from quota import read_quota
from monitor import Monitor
from preview import PreviewStore, PreviewTooLarge, MIB, preview_failure
from turn_questions import latest
from thread_actions import OPERATIONS, organize, snapshot
import time
import subprocess
import pathlib
import uuid
import fcntl
import os
import sys
import select_session as local
import api

P = pathlib.Path
here = P(__file__).resolve().parent
sys.path.insert(0, str(here / "libs"))
from websockets.sync.client import unix_connect

codex = P.home() / ".codex"
secret = (here / "worker.key").read_text().strip()
assert len(secret) == 64


def catalogue():
    return snapshot(codex)[0]


def post(data, endpoint="worker"):
    raw = data if isinstance(data, bytes) else json.dumps(data, ensure_ascii=False).encode()
    args = [
        "curl",
        "-fsS",
        "--max-time",
        "10",
        "-H",
        "@-",
        "-H",
        "Content-Type: application/json",
        "--data-binary",
        "@-",
    ]
    # Feed the credential over a private descriptor and JSON through stdin.
    import tempfile

    with tempfile.TemporaryFile() as headers:
        headers.write(("Authorization: Bearer " + secret + "\n").encode())
        headers.seek(0)
        args[args.index("@-")] = "@/dev/fd/" + str(headers.fileno())
        args.append(api.cfg["apiUrl"] + "/api/peak/" + endpoint)
        return json.loads(
            subprocess.check_output(args, input=raw, pass_fds=(headers.fileno(),))
        )


class ActiveWriter(Exception):
    """The original desktop process still owns this thread."""


class ForkDependency(Exception):
    """Codex prevented deletion to preserve another thread's history."""


def restore(tid=None, payload=None, removal=None, repair_sid=None, expected_sid=None):
    if payload is None and tid not in catalogue():
        raise ValueError()
    listing = payload is not None and payload["op"] == "list"
    with (nullcontext() if listing else open(local.base / "lock", "w")) as lock:
        if lock is not None:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        api.bearer = api.api("auth", "POST", dict(accessToken=api.cfg["cliApiToken"]))[
            "token"
        ]
        local.bearer = api.bearer
        if expected_sid is not None:
            row = next((r for r in api.api("peak/status")["threads"] if r["id"] == tid), None)
            if (not row or row.get("sid") != expected_sid or row.get("frozen")
                    or (local.base / tid / "session").read_text().strip() != expected_sid):
                return dict(ok=False, skip=True)
            if row.get("active") or tid in reconnect.running(local.hapi, local.sock):
                return dict(ok=False)
            if not reconnect.eligible(api.api("sessions/" + expected_sid)["session"], tid):
                return dict(ok=False, skip=True)
        with unix_connect(
            str(local.sock), max_size=128 * 1024 * 1024, open_timeout=4, close_timeout=1
        ) as ws:

            def call(method, params):
                ws.send(json.dumps(dict(id=1, method=method, params=params)))
                while True:
                    obj = json.loads(ws.recv(timeout=60 if method == "thread/resume" else 12))
                    if obj.get("id") == 1:
                        if "error" in obj:
                            err = obj["error"]
                            if (
                                method == "thread/resume"
                                and err.get("code") == -32600
                                and "already has an active writer"
                                in err.get("message", "")
                            ):
                                raise ActiveWriter()
                            if method == "thread/delete" and "forked history still references" in err.get("message", ""):
                                raise ForkDependency()
                            raise ValueError(method)
                        return obj["result"]

            call("initialize", dict(clientInfo=dict(name="peak_remote", version="2"), capabilities=dict(experimentalApi=True)))
            ws.send(json.dumps(dict(method="initialized")))
            if payload is not None:
                if payload["op"] in OPERATIONS:
                    return organize(payload, call, attach, codex)
                return workspace(payload, call, attach)
            if removal in ("erase", "archive"):
                parent = snapshot(codex)[1]["locations"].get(tid, {}).get("hasFork", False)
                if parent != (removal == "archive"):
                    return dict(ok=False, error="分支状态已变化，请刷新后重新选择")
                thread = call("thread/read", dict(threadId=tid, includeTurns=False))["thread"]
                if thread["id"] != tid or thread["status"]["type"] not in ("idle", "notLoaded"):
                    return dict(ok=False, error="会话正在工作，请结束任务后再操作")
                binding = next((t for t in api.api("peak/status")["threads"] if t["id"] == tid), None)
                if not binding:
                    return dict(ok=False, error="会话已变更，请刷新")
                if binding.get("sid"):
                    session = api.api("sessions/" + binding["sid"])["session"]
                    if (session.get("thinking") or session.get("pendingRequestsCount") or session.get("attachedJob")
                            or session["metadata"].get("codexSessionId") != tid):
                        return dict(ok=False, error="会话仍有任务或绑定已变化，请刷新")
                method = "thread/archive" if removal == "archive" else "thread/delete"
                call(method, dict(threadId=tid))
                if tid in catalogue():
                    return dict(ok=False, error="Mac 尚未确认操作结果，请刷新会话列表")
                return dict(ok=True)
            loaded = tid in {r["threadId"] for r in local.loaded()}
            if repair_sid is not None:
                thread = call("thread/read", dict(threadId=tid, includeTurns=False))["thread"]
                status = thread["status"]
                # A frozen phone view can leave the native turn running. Only
                # attach to its existing writer, never resume or restart it.
                observing = loaded and status["type"] == "active" and status.get("activeFlags") == []
                if thread["id"] != tid or (status["type"] not in ("idle", "notLoaded") and not observing):
                    return dict(ok=False, error="Mac 会话状态待确认，请稍后再修复")
            if not loaded:
                result = call("thread/resume", dict(threadId=tid))
                if result["thread"]["id"] != tid:
                    raise ValueError()
            return attach(tid, repair_sid, expected_sid)


def attach(tid, repair_sid=None, expected_sid=None):
    message = local.connect(dict(threadId=tid), repair_sid=repair_sid, expected_sid=expected_sid)
    if message.startswith("暂时"):
        return dict(ok=False, error="连接未完成，已保留原会话，请刷新后重试")
    sid = (local.base / tid / "session").read_text().strip()
    s = api.api("sessions/" + sid)["session"]
    if not s["active"] or s["metadata"]["codexSessionId"] != tid:
        raise ValueError()
    return dict(ok=True, sid=sid)


def release(tid):
    if tid not in catalogue():
        raise ValueError()
    with open(local.base / "lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        api.bearer = api.api("auth", "POST", dict(accessToken=api.cfg["cliApiToken"]))["token"]
        binding = next((r for r in api.api("peak/status")["threads"] if r["id"] == tid), None)
        if not binding or not binding.get("sid"):
            return dict(ok=False, error="会话未同步")
        path = "sessions/" + str(uuid.UUID(binding["sid"]))
        session = api.api(path)["session"]
        metadata = session["metadata"]
        if metadata.get("codexSessionId") != tid or metadata.get("codexRuntime", {}).get("kind") != "attached":
            raise ValueError()
        if session.get("thinking") or session.get("pendingRequestsCount") or session.get("attachedJob"):
            return dict(ok=False, error="会话仍有任务，请结束后再释放")
        loaded = {r["threadId"] for r in local.loaded()}
        if tid in loaded and len(loaded)>1 and not shared_desktop():
            return dict(ok=False, error="共享服务有其他会话，请用共享模式打开 ChatGPT")
        if session["active"]:
            # Archiving blocks the next manual attach. Detach only this binding.
            root = local.base / tid
            sid = str(uuid.UUID(binding["sid"]))
            if (root / "session").read_text().strip() != sid:
                return dict(ok=False, error="本地会话与服务器不一致，请先刷新")
            view = root / uuid.UUID((root / "current").read_text()).hex
            if not view.is_dir():
                return dict(ok=False, error="没有找到本机会话连接")
            subprocess.run([local.hapi, "detach", sid],
                           env=dict(os.environ, HAPI_HOME=str(view)),
                           capture_output=True, timeout=12, check=True)
            for _ in range(12):
                if not api.api(path)["session"]["active"]:
                    break
                time.sleep(0.25)
        if api.api(path)["session"]["active"]:
            return dict(ok=False, error="正在断开，请刷新确认")
        # The dedicated daemon retains its writer even after detach. Never recycle
        # it under a shared desktop client or when other threads are loaded.
        if tid in loaded and not shared_desktop():
            with unix_connect(str(local.sock), open_timeout=3) as ws:
                def rpc(i,method,params):
                    ws.send(json.dumps(dict(id=i,method=method,params=params)))
                    while True:
                        r=json.loads(ws.recv(timeout=4))
                        if r.get("id")==i:
                            return r["result"]
                rpc(1,"initialize",dict(clientInfo=dict(name="peak_release",version="1")))
                ws.send(json.dumps(dict(method="initialized")))
                ids=rpc(2,"thread/loaded/list",{})
                if not ids["data"]:
                    return dict(ok=True)
                if ids["data"] != [tid] or ids.get("nextCursor") or rpc(3,"thread/read",dict(threadId=tid))["thread"]["status"]["type"]!="idle":
                    return dict(ok=False,error="已断开，后台仍有任务，暂时无法释放")
            subprocess.run(["/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin/codex","app-server","daemon","stop"],check=True,timeout=10,stdout=subprocess.DEVNULL)
            subprocess.run(["/bin/sh",str(here/"start.sh")],check=True,timeout=15,stdout=subprocess.DEVNULL)
            if tid in {r["threadId"] for r in local.loaded()}:
                return dict(ok=False,error="已断开，但桌面进程仍在使用")
        return dict(ok=True)


def shared_desktop():
    # Dock launches have no launcher PID file. Avoid recycling the daemon
    # whenever the desktop is running, even if its transport is unknown.
    return subprocess.run(["/usr/bin/pgrep", "-x", "ChatGPT"],
                          stdout=subprocess.DEVNULL).returncode == 0


def task_states(ids, inspect_questions=False, *, allowed=None, timeout=5):
    """Only read active-turn items for an explicit pending-question check."""
    allowed = catalogue() if allowed is None else allowed
    states = {}
    deadline = time.monotonic() + timeout
    with unix_connect(str(local.sock), open_timeout=min(2, timeout), close_timeout=min(.25, timeout),
                      max_size=32 * 1024 * 1024 if inspect_questions else 1024 * 1024) as ws:

        def rpc(i, method, params):
            ws.send(json.dumps(dict(id=i, method=method, params=params)))
            while True:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise TimeoutError()
                r = json.loads(ws.recv(timeout=remaining))
                if r.get("id") == i and "method" not in r:
                    if "error" in r and (timeout < 5 or i == 1 or len(ids) == 1):
                        raise OSError("native read unavailable")
                    return r.get("result") or {}

        rpc(1, "initialize", dict(clientInfo=dict(name="peak_tasks", version="1"),
                                  capabilities=dict(experimentalApi=True)))
        ws.send(json.dumps(dict(method="initialized")))
        for index, tid in enumerate(ids[:16], 2):
            if tid not in allowed:
                continue
            seq = iter((index * 2, index * 2 + 1))
            row = latest(tid, lambda method, params: rpc(next(seq), method, params), inspect_questions)
            if row:
                states[tid] = row
    return dict(ok=True, now=int(time.time()), states=states)


def reconnect_one(tid, sid=None, repair_sid=None, *, workspaces=None):
    try:
        # Check in the isolated helper before acquiring the attachment lock or
        # touching native state. A disconnected disk cannot stall the index loop.
        issue = workspaces.check(tid) if workspaces else "unknown"
        message = {
            "timeout": "Mac 读取项目目录超时，已暂停本项目的恢复，请检查磁盘连接",
            "denied": "Mac 无权读取项目目录，请确认访问权限后重试",
            "missing": "Mac 上找不到项目目录，请检查磁盘和项目位置",
        }.get(issue)
        if message:
            return dict(ok=False, paused=True, error=message)
        return restore(tid, expected_sid=sid, repair_sid=repair_sid)
    except ActiveWriter:
        return dict(ok=False, error="Mac 正在独立使用，请完全退出并重新打开 ChatGPT 后再恢复")
    except Exception as exc:
        print("reconnect", type(exc).__name__, flush=True)
        return dict(ok=False, error="恢复未完成，请稍后刷新并检查 Mac 连接")


def upload_preview(store, task, allowed):
    key = uuid.UUID(task["key"]).hex
    try:
        if task["tid"] not in allowed:
            raise ValueError()
        value = store.read(task["tid"], task["kind"], task["ref"])
        raw = json.dumps(dict(ok=True, **value), ensure_ascii=False).encode()
        if len(raw) > 16*MIB:
            raise PreviewTooLarge()
    except Exception as error:
        raw = json.dumps(preview_failure(error)).encode()
    try:
        for offset in range(0, len(raw), MIB):
            last = int(offset+MIB >= len(raw))
            if not post(raw[offset:offset+MIB], f"preview/mac/{key}/{offset}/{last}").get("ok"):
                break
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        print("preview upload", type(exc).__name__, flush=True)


last_contact = 0.0


def heartbeat():
    # Only add traffic if the normal command loop is busy. Never consume a command here.
    while True:
        time.sleep(5)
        if last_contact and 6 < time.monotonic() - last_contact < 120 and local.sock.is_socket():
            try:
                post(dict(heartbeat=True))
            except Exception as error:
                print("heartbeat", type(error).__name__, flush=True)


def mac_operation(payload):
    prepared = prepare(payload)
    if prepared is not None and "ok" in prepared:
        return prepared
    return restore(payload=prepared or payload)


class Reads:
    """Never let a quota fetch, rollout scan or stalled disk monopolize dispatch."""
    operations = ("tasks", "questions", "quota", "monitor", "delivery")

    def __init__(self):
        self.monitor = Monitor(codex / "sessions")
        self.workspaces = delivery.Workspaces(codex)
        self.reads = ThreadPoolExecutor(3, thread_name_prefix="peak-read")
        self.receipts = ThreadPoolExecutor(2, thread_name_prefix="peak-delivery")
        self.capacity = threading.BoundedSemaphore(8)
        self.urgent = threading.BoundedSemaphore(4)

    def close(self):
        self.reads.shutdown()
        self.receipts.shutdown()
        self.workspaces.close()

    def submit(self, cmd, titles):
        pool, gate = (self.receipts, self.urgent) if cmd["op"] == "delivery" else (self.reads, self.capacity)
        if not gate.acquire(blocking=False):
            return False
        pool.submit(self.reply, cmd, titles, time.monotonic()).add_done_callback(lambda _: gate.release())
        return True

    def reply(self, cmd, titles, received_at):
        try:
            if time.monotonic()-received_at > (2 if cmd["op"] == "delivery" else 8):
                return
            result = self.read(cmd, titles)
        except Exception as exc:
            print(cmd["op"], type(exc).__name__, flush=True)
            result = dict(ok=False)
        try:
            # A read finisher must never take the next command (especially a write).
            post(dict(resultOnly=True, key=cmd["key"], result=result))
        except Exception as exc:
            print("read result", type(exc).__name__, flush=True)

    def read(self, cmd, titles):
        op, data = cmd["op"], cmd["payload"]
        if op in ("tasks", "questions"):
            return task_states(data, op == "questions", allowed=titles)
        if op == "quota":
            return read_quota(unix_connect, local.sock)

        def quick(ids):
            return task_states(ids, allowed=titles, timeout=1.1)

        if op == "delivery":
            if data["tid"] not in titles:
                return dict(ok=False)
            return delivery.inspect(local.base, data, self.workspaces, quick)
        ids = set(data) & set(titles)
        result = self.monitor.collect(ids)
        if not result.get("ok"):
            return result
        # Copy before extending the cached monitor snapshot.
        result = dict(result, workspaces=self.workspaces.known(ids))
        try:
            result["processes"] = reconnect.process_usage(local.hapi, local.sock, ids)
        except (OSError, ValueError, subprocess.SubprocessError):
            pass
        pending = [t for t in ids if data[t]]
        if pending:
            result["codex"], result["questions"] = delivery.native(
                lambda batch: task_states(batch, True, allowed=titles), pending)
        else:
            # One lightweight native handshake, not a scan of every thread.
            result["codex"], _ = delivery.native(quick, [])
        return result if len(json.dumps(result).encode()) <= 1500000 else dict(ok=False)


def run():
    global last_contact
    store = PreviewStore(codex, here / "preview-cache")
    transfers = ThreadPoolExecutor(max_workers=3, thread_name_prefix="peak-preview")
    reads = Reads()
    recovery = reconnect.Recovery(here / "reconnect.json")
    pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="peak-attach")
    job = None
    operation = None
    capture = None
    next_scan = 0
    long_poll = False
    previous = None
    delay = 1
    body = {}
    while True:
        try:
            if not local.sock.is_socket():
                subprocess.run(
                    ["/bin/sh", str(here / "start.sh")], check=True, timeout=18
                )
            titles, sidebar = snapshot(codex)
            current = (list(titles.items()), sidebar)
            if current != previous:
                body.update(titles=titles, sidebar=sidebar)
            now = time.monotonic()
            if now >= next_scan:
                try:
                    stamp = local.sock.stat()
                    generation = (stamp.st_ino, stamp.st_ctime_ns)
                    live = reconnect.connections(local.base, reconnect.running(local.hapi, local.sock))
                    recovery.observe(generation, live, now)
                    if capture is None or capture.done():
                        capture = transfers.submit(store.follow, set(live) & set(titles))
                    next_scan = now + 4
                except (OSError, subprocess.SubprocessError) as exc:
                    print("reconnect scan", type(exc).__name__, flush=True)
            if job and job[0].done() and "key" not in body:
                future, tid, key = job
                job = None
                result = future.result()
                if key:
                    body.update(key=key, result=result)
                if result.get("ok"):
                    recovery.confirm(tid, result["sid"])
                    if not key:
                        print("reconnect confirmed", flush=True)
                elif result.get("skip"):
                    recovery.forget(tid)
                elif not key and result.get("paused"):
                    recovery.pause(tid, now)
                elif not key:
                    recovery.failed(tid, now)
                next_scan = 0
            if operation and operation[0].done() and "key" not in body:
                future, key = operation
                operation = None
                try:
                    result = future.result()
                except Exception as exc:
                    print("mac operation", type(exc).__name__, flush=True)
                    result = dict(ok=False, error="操作未完成，请刷新核对")
                body.update(key=key, result=result)
                previous = None
            if long_poll and not body:
                body["waitMs"] = 400 if operation or job or recovery.next(now) else 4000
            response = post(body)
            long_poll = response.get("longPoll") is True
            last_contact = time.monotonic()
            if response.get("previews"):
                for task in response["previews"]:
                    transfers.submit(upload_preview, store, task, set(titles))
            previous = current if response.get("index", True) else None
            body = {}
            delay = 1
            if "key" in response:
                try:
                    if response["op"] in reads.operations:
                        if long_poll:
                            if reads.submit(response, titles):
                                continue
                            result = dict(ok=False, busy=True)
                        else:
                            result = reads.read(response, titles)
                    elif operation and response["op"] in ("release", "erase", "archive", "restore", "repair", "mac"):
                        result = dict(ok=False, error="Mac 正在处理上一项操作")
                    elif job and (
                        response["op"] in ("release", "erase", "archive")
                        or (response["op"] == "mac"
                            and response["payload"]["op"] not in ("memory-get", "memory-set", "list"))
                    ):
                        result = dict(ok=False, error="正在恢复会话，请稍后重试")
                    elif response["op"] == "mac":
                        if response["payload"]["op"] in ("memory-get", "memory-set"):
                            result = mac_operation(response["payload"])
                        else:
                            operation = (pool.submit(mac_operation, response["payload"]), response["key"])
                            continue
                    elif response["op"] in ("erase", "archive"):
                        result = restore(tid=response["id"], removal=response["op"])
                    elif response["op"] == "release":
                        result = release(response["id"])
                        if result.get("ok"):
                            recovery.forget(response["id"])
                    elif response["op"] in ("restore", "repair"):
                        if job:
                            result = dict(ok=False, error="会话正在恢复，请稍后刷新")
                        else:
                            tid = response["id"]
                            repair = str(uuid.UUID(response["payload"]["sid"])) if response["op"] == "repair" else None
                            job = (pool.submit(reconnect_one, tid, repair_sid=repair, workspaces=reads.workspaces), tid, response["key"])
                            continue
                    else:
                        result = dict(ok=False, error="无法识别的操作，请更新 Mac 服务")
                except ForkDependency:
                    result = dict(ok=False, error="有分支仍在使用原记录，不能永久删除。可移除同步或归档。")
                except ActiveWriter:
                    result = dict(ok=False, error="Mac 正在独立使用，请完全退出并重新打开 ChatGPT 后再恢复")
                except Exception as e:
                    stage = str(e) if str(e) in ("thread/read", "thread/delete", "thread/archive") else ""
                    print(response["op"], type(e).__name__, stage, flush=True)
                    if response["op"] in ("erase", "archive"):
                        result = dict(ok=False, error="未收到 Mac 的操作确认，同步副本已保留，请刷新后检查")
                    else:
                        result = dict(ok=False, error="操作未完成，请刷新并检查 Mac 上的 Codex 共享模式")
                body = dict(key=response["key"], result=result)
                continue
            if not job and not operation and next_scan and (candidate := recovery.next(time.monotonic())):
                tid, sid = candidate
                job = (pool.submit(reconnect_one, tid, sid, workspaces=reads.workspaces), tid, None)
            if not long_poll:
                time.sleep(.65 if operation or job or recovery.pending else 4)
        except Exception as e:
            print("retry", type(e).__name__, flush=True)
            previous = None
            time.sleep(delay)
            delay = min(15, delay * 2)


if __name__ == "__main__":
    threading.Thread(target=heartbeat, daemon=True, name="peak-heartbeat").start()
    run()
