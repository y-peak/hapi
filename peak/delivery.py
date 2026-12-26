"""Local-only delivery evidence and isolated workspace checks for delayed messages."""
from concurrent.futures import ThreadPoolExecutor
import json
import os
import sqlite3
import subprocess
import sys
import threading
import time
import uuid

import reconnect


def received(base, request):
    """None means a different view. A positive receipt never proves execution."""
    tid = str(uuid.UUID(request["tid"]))
    sid = str(uuid.UUID(request["sid"]))
    root = base / tid
    try:
        ident = uuid.UUID((root / "current").read_text().strip()).hex
        if reconnect.connections(base, [tid]).get(tid) != sid:
            return None
        folder = root / ident / "codex-runtimes" / "queues"
        path = folder / (sid + ".delivery.json")
        if path.is_file():
            ack = json.loads(path.read_text())
            if not isinstance(ack, list):
                return []
            ids = set(ack)
        else:
            # Already-running bridges can only prove a receipt after writing their ledger.
            ledger = folder / (sid + ".queue.json")
            if not ledger.is_file() or ledger.stat().st_size > 4 * 1024 * 1024:
                return []
            state = json.loads(ledger.read_bytes())
            ids = {key for key, entry in state.get("entries", state).items()
                   if isinstance(entry, dict) and entry.get("state") in ("unknown", "queued", "consumed")}
        if uuid.UUID((root / "current").read_text().strip()).hex != ident:
            return None
        return [key for key in request["ids"] if key in ids]
    except (OSError, ValueError, TypeError, AttributeError):
        return []


# Do not stat/scandir a removable volume from the index loop. A TCC decision may
# spend minutes in the kernel. Only read one directory entry, never its content.
_CHECK = """
import os, sys
try:
    with os.scandir(sys.stdin.buffer.read()) as items:
        next(items, None)
except PermissionError:
    sys.exit(13)
except (FileNotFoundError, NotADirectoryError):
    sys.exit(2)
except OSError:
    sys.exit(1)
"""


def probe(path):
    try:
        status = subprocess.run([sys.executable, "-I", "-S", "-B", "-c", _CHECK],
                                input=os.fsencode(path), timeout=1, stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL).returncode
        return {0: "ok", 2: "missing", 13: "denied"}.get(status, "unavailable")
    except subprocess.TimeoutExpired:
        return "timeout"
    except OSError:
        return "unavailable"


class Workspaces:
    """Share a short-lived read per folder. The monitor only reads cached results."""
    def __init__(self, codex):
        self.codex = codex
        self.lock = threading.Lock()
        self.paths = {}
        self.recent = {}
        self.pool = ThreadPoolExecutor(2, thread_name_prefix="peak-directory")

    def close(self):
        self.pool.shutdown()

    def start(self, tid):
        try:
            with sqlite3.connect((self.codex / "state_5.sqlite").as_uri()+"?mode=ro", uri=True, timeout=.25) as db:
                row = db.execute("SELECT cwd FROM threads WHERE id=? AND archived=0", (tid,)).fetchone()
            if not row or not row[0] or not os.path.isabs(row[0]):
                return None
        except sqlite3.Error:
            return None
        path = row[0]
        with self.lock:
            now = time.monotonic()
            self.recent = {p: v for p, v in self.recent.items() if now-v[0] < 30 or not v[1].done()}
            self.paths = {t: p for t, p in self.paths.items() if p in self.recent}
            if path not in self.recent:
                if len(self.recent) >= 32:
                    return None
                self.recent[path] = (now, self.pool.submit(probe, path))
            self.paths[tid] = path
            return self.recent[path][1]

    @staticmethod
    def result(check):
        if check is None:
            return "unknown"
        try:
            return check.result(timeout=1.1)
        except TimeoutError:
            # A queued check cannot attest to a problem with this directory.
            return "timeout" if check.running() else "unavailable"
        except Exception:
            return "unavailable"

    def check(self, tid):
        return self.result(self.start(tid))

    def known(self, tids):
        with self.lock:
            now = time.monotonic()
            results = {}
            for tid in tids:
                entry = self.recent.get(self.paths.get(tid))
                if entry and now-entry[0] < 30 and entry[1].done() and not entry[1].exception():
                    results[tid] = entry[1].result()
            return results


def native(reader, ids):
    try:
        return "ok", reader(ids)["states"]
    except TimeoutError:
        return "timeout", {}
    except Exception:
        return "unavailable", {}


def inspect(base, request, workspaces, reader):
    tid = request["tid"]
    ids = received(base, request)
    if ids is None:
        return dict(ok=True, received=[], health=dict(bridge="offline"))
    check = workspaces.start(tid) if request.get("probe") else None
    codex, states = native(reader, [tid])
    state = states.get(tid, {})
    health = dict(bridge="online", codex=codex)
    if check:
        health["workspace"] = workspaces.result(check)
    return dict(ok=True, received=ids, health=health,
                activeSince=state.get("startedAt") if state.get("status") == "inProgress" else None)
