"""One-shot rolling upgrade of an existing Peak attachment after its native turn."""
import fcntl
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid

HOME = Path.home() / ".hapi/peak"
sys.path.insert(0, str(HOME))
import worker as worker  # use the installed worker's API, socket and attachment checks


def check_idle(tid, sid, view):
    session = worker.api.api("sessions/" + sid)["session"]
    meta = session["metadata"]
    if (not session["active"] or meta.get("codexSessionId") != tid
            or (meta.get("codexRuntime") or {}).get("state") != "attached"
            or meta.get("conversationHistoryDiverged")):
        raise RuntimeError("attachment changed")
    if session.get("thinking") or session.get("backgroundTaskCount") or session.get("attachedJob"):
        return False
    # Completed turns can retain obsolete async prompts. Never detach a live turn,
    # pending approval, or unconfirmed input.
    requests = (session.get("agentState") or {}).get("requests") or {}
    if any(not key.startswith("codex-async-question:") for key in requests):
        return False
    queue = view / "codex-runtimes/queues" / (sid + ".queue.json")
    if queue.exists():
        ledger = json.loads(queue.read_text())
        if any(e["state"] in ("unknown", "queued") for e in ledger.get("entries", ledger).values()):
            return False
    # Include Hub-only inputs which have not reached a local ledger yet.
    if worker.post(dict(canReload=sid)).get("idle") is not True:
        return False
    state = worker.task_states([tid])["states"].get(tid, {})
    return state.get("status") in ("completed", "interrupted", "failed")


def reload_idle(tid, sid, pid, *, once=False):
    local = worker.local
    root = HOME / tid
    view = root / uuid.UUID((root / "current").read_text().strip()).hex
    deadline = time.monotonic() + 3600
    while time.monotonic() < deadline:
        command = subprocess.run(["/bin/ps", "-ww", "-p", str(pid), "-o", "args="],
                                 capture_output=True, text=True).stdout.strip()
        if command not in (f"{local.hapi} attach {tid} --socket {local.sock}",
                           f"{local.hapi} attach {tid} --socket {local.sock} --new-view"):
            raise RuntimeError("original bridge already exited")
        if worker.reconnect.connections(HOME, [tid]).get(tid) != sid:
            raise RuntimeError("binding changed")
        if check_idle(tid, sid, view):
            # A maintenance switch may only detach after the folder has answered.
            checks = worker.delivery.Workspaces(worker.codex)
            try:
                if checks.check(tid) != "ok":
                    print("Skipped, workspace not confirmed", flush=True)
                    return False
            finally:
                checks.close()
            with open(HOME / "lock", "w") as lock:
                fcntl.flock(lock, fcntl.LOCK_EX)
                if (root / "current").read_text().strip() != view.name or (root / "session").read_text().strip() != sid:
                    raise RuntimeError("binding changed")
                if not check_idle(tid, sid, view):
                    if once:
                        return False
                    continue
                subprocess.run([local.hapi, "detach", sid], env=dict(os.environ, HAPI_HOME=str(view)),
                               timeout=15, check=True, capture_output=True)
            for _ in range(60):
                if (tid not in worker.reconnect.running(local.hapi, local.sock)
                        and not worker.api.api("sessions/" + sid)["session"]["active"]):
                    break
                time.sleep(.25)
            else:
                raise TimeoutError("detach not confirmed")
            result = worker.restore(tid, expected_sid=sid)
            if not result.get("ok") or result.get("sid") != sid:
                raise RuntimeError("could not verify original session")
            print("Original session reconnected", flush=True)
            return True
        if once:
            print("Skipped, attachment is busy", flush=True)
            return False
        time.sleep(8)
    raise TimeoutError("still busy, left connected")


if __name__ == "__main__":
    reload_idle(str(uuid.UUID(sys.argv[1])), str(uuid.UUID(sys.argv[2])), int(sys.argv[3]), once="--if-idle" in sys.argv[4:])
