"""Mac-only bridge. Never accept paths or commands from the network."""

import json
import sqlite3
import time
import subprocess
import pathlib
import uuid
import fcntl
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
    with sqlite3.connect(
        (codex / "state_5.sqlite").as_uri() + "?mode=ro", uri=True
    ) as db:
        rows = db.execute("""select id,coalesce(nullif(name,''),title) from threads
            where archived=0 and agent_path is null and attached_thread_parent_id is null
            and source in ('vscode','cli','exec','appServer') order by updated_at desc""")
        return {
            str(uuid.UUID(t)): (
                " ".join((label or "").split())[:80] or "未命名 " + t[-6:]
            )
            for t, label in rows
        }


def post(data):
    raw = json.dumps(data, ensure_ascii=False).encode()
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
        args.append(api.cfg["apiUrl"] + "/api/peak/worker")
        return json.loads(
            subprocess.check_output(args, input=raw, pass_fds=(headers.fileno(),))
        )


class ActiveWriter(Exception):
    """The original desktop process still owns this thread."""


def restore(tid, retry=False):
    if tid not in catalogue():
        raise ValueError()
    with open(local.base / "lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if retry and (local.base / tid / "session").exists():
            # Never recreate a copy removed on the phone during the wait.
            return dict(ok=False, error="请重新选择恢复")
        api.bearer = api.api("auth", "POST", dict(accessToken=api.cfg["cliApiToken"]))[
            "token"
        ]
        local.bearer = api.bearer
        with unix_connect(
            str(local.sock), max_size=128 * 1024 * 1024, open_timeout=4
        ) as ws:

            def call(method, params):
                ws.send(json.dumps(dict(id=1, method=method, params=params)))
                while True:
                    obj = json.loads(ws.recv(timeout=12))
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
                            raise ValueError(method)
                        return obj["result"]

            call("initialize", dict(clientInfo=dict(name="peak_remote", version="2")))
            ws.send(json.dumps(dict(method="initialized")))
            if tid not in {r["threadId"] for r in local.loaded()}:
                result = call("thread/resume", dict(threadId=tid))
                if result["thread"]["id"] != tid:
                    raise ValueError()
            message = local.connect(dict(threadId=tid))
            if message.startswith("暂时"):
                return dict(ok=False, error="连接未完成，已保留原会话，请刷新后重试")
            sid = (local.base / tid / "session").read_text().strip()
            s = api.api("sessions/" + sid)["session"]
            if not s["active"] or s["metadata"]["codexSessionId"] != tid:
                raise ValueError()
            return dict(ok=True, sid=sid)


def request_restore(tid, pending):
    pending.pop(tid, None)
    try:
        return restore(tid)
    except ActiveWriter:
        if (local.base / tid / "session").exists():
            return dict(
                ok=False,
                error="原桌面进程正在使用会话，请在 Mac 上完全退出并重开 ChatGPT 后重试",
            )
        pending[tid] = (time.monotonic() + 1800, time.monotonic() + 8)
        return dict(
            ok=False, error="请在 Mac 按 ⌘Q 退出并重开 ChatGPT，30 分钟内自动重试"
        )


def retry_pending(pending, titles):
    now = time.monotonic()
    for tid, (deadline, due) in list(pending.items()):
        if (
            tid not in titles
            or now >= deadline
            or (local.base / tid / "session").exists()
        ):
            pending.pop(tid)
        elif now >= due:
            # Only a definite ownership conflict is safe to repeat.
            pending.pop(tid)
            try:
                result = restore(tid, retry=True)
                print("deferred restore", result["ok"], flush=True)
            except ActiveWriter:
                pending[tid] = (deadline, now + 10)
            except Exception as e:
                print("deferred restore", type(e).__name__, flush=True)
            break


def run():
    pending = {}
    previous = None
    delay = 1
    body = {}
    while True:
        try:
            if not local.sock.is_socket():
                subprocess.run(
                    ["/bin/sh", str(here / "start.sh")], check=True, timeout=18
                )
            titles = catalogue()
            if list(titles.items()) != previous:
                body["titles"] = titles
            response = post(body)
            previous = list(titles.items()) if response.get("index", True) else None
            body = {}
            delay = 1
            if "key" in response:
                try:
                    result = request_restore(response["id"], pending)
                except Exception as e:
                    print("restore", type(e).__name__, flush=True)
                    result = dict(
                        ok=False, error="恢复失败，请确认 Mac 上的 Codex 可用，再重试"
                    )
                body = dict(key=response["key"], result=result)
                continue
            retry_pending(pending, titles)
            time.sleep(4)
        except Exception as e:
            print("retry", type(e).__name__, flush=True)
            previous = None
            time.sleep(delay)
            delay = min(15, delay * 2)


if __name__ == "__main__":
    run()
