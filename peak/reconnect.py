"""Reconnect only previously verified Mac attachments after a daemon restart."""
import json
import os
import re
import subprocess
import uuid


def process_usage(hapi, socket, selected):
    """Aggregate exact attach processes only; no command lines leave the Mac."""
    result = {}
    args = subprocess.check_output(["/bin/ps", "-awwxo", "rss=,%cpu=,args="], text=True, errors="replace", timeout=2)
    pattern = re.escape(hapi) + r" attach ([a-f0-9-]{36}) --socket " + re.escape(str(socket)) + r"(?: --new-view)?"
    for line in args.splitlines():
        parts = line.split(None, 2)
        if len(parts) != 3 or not (m := re.fullmatch(pattern, parts[2])) or m[1] not in selected:
            continue
        row = result.setdefault(m[1], dict(count=0, rssKiB=0, cpu=0.0))
        row["count"] += 1
        row["rssKiB"] += int(parts[0])
        row["cpu"] = round(row["cpu"] + float(parts[1]), 1)
    return result


def running(hapi, socket):
    # Match only this installation's attach commands, never desktop-owned threads.
    output = subprocess.run(["/usr/bin/pgrep", "-x", "hapi"], capture_output=True, text=True)
    if output.returncode == 1:
        return []
    output.check_returncode()
    args = subprocess.check_output(["/bin/ps", "-ww", "-p", ",".join(output.stdout.split()),
                                    "-o", "args="], text=True)
    pattern = re.escape(hapi) + r" attach ([a-f0-9-]{36}) --socket " + re.escape(str(socket)) + r"(?: --new-view)?"
    return [m[1] for line in args.splitlines() if (m := re.fullmatch(pattern, line))]


def connections(base, tids):
    live = {}
    for tid in tids:
        try:
            root = base / str(uuid.UUID(tid))
            view = root / uuid.UUID((root / "current").read_text().strip()).hex
            sid = str(uuid.UUID((root / "session").read_text().strip()))
            if ("Attached HAPI session: " + sid) in (view / "connect.log").read_text().splitlines():
                live[tid] = sid
        except (OSError, ValueError):
            continue
    return live


def eligible(session, tid):
    meta = session.get("metadata") or {}
    runtime = meta.get("codexRuntime") or {}
    return (session.get("active") is False and meta.get("codexSessionId") == tid
            and runtime.get("kind") == "attached" and runtime.get("state") != "history-changed"
            and not meta.get("conversationHistoryDiverged")
            and not any(session.get(k) for k in ("thinking", "pendingRequestsCount", "attachedJob")))


class Recovery:
    def __init__(self, path):
        self.path = path
        self.generation = None
        self.live = {}
        self.missing = {}
        self.retry = {}
        self.settling = {}
        self.saved = None
        try:
            data = json.loads(path.read_text())
            self.pending = {str(uuid.UUID(k)): str(uuid.UUID(v)) for k, v in data.items()}
        except (OSError, ValueError, TypeError, AttributeError):
            self.pending = {}

    def save(self):
        data = {**self.pending, **self.live}
        if self.saved != data:
            tmp = self.path.with_suffix(".tmp")
            with tmp.open("w") as out:
                os.fchmod(out.fileno(), 0o600)
                json.dump(data, out)
            tmp.replace(self.path)
            self.saved = data

    def observe(self, generation, live, now):
        if self.generation != generation:
            self.pending.update(self.live)
            # Old bridges can linger briefly after a socket replacement.
            self.settling = {tid: now + 15 for tid in self.pending if live.get(tid) == self.pending[tid]}
            self.live.clear()
            self.missing.clear()
            self.generation = generation
        for tid in list(self.live):
            # Writers may exit briefly before the control socket is replaced.
            if tid not in live and now - self.missing.setdefault(tid, now) >= 15:
                self.live.pop(tid)
                self.missing.pop(tid)
        for tid, until in list(self.settling.items()):
            if now >= until or live.get(tid) != self.pending.get(tid):
                self.settling.pop(tid)
        for tid, sid in live.items():
            if tid in self.settling:
                continue
            self.pending.pop(tid, None)
            self.retry.pop(tid, None)
            self.missing.pop(tid, None)
            self.live[tid] = sid
        self.save()

    def next(self, now):
        return next(((tid, sid) for tid, sid in self.pending.items()
                     if tid not in self.settling and self.retry.get(tid, (0, 0))[1] <= now), None)

    def confirm(self, tid, sid):
        self.pending.pop(tid, None)
        self.settling.pop(tid, None)
        self.retry.pop(tid, None)
        self.missing.pop(tid, None)
        self.live[tid] = sid
        self.save()

    def forget(self, tid):
        for table in (self.live, self.pending, self.missing, self.retry, self.settling):
            table.pop(tid, None)
        self.save()

    def pause(self, tid, now):
        # Waiting for a volume must not exhaust the retry budget or delay other folders.
        self.retry[tid] = self.retry.get(tid, (0, 0))[0], now + 30

    def failed(self, tid, now):
        count = self.retry.get(tid, (0, 0))[0] + 1
        if count >= 3:
            self.forget(tid)
        else:
            self.retry[tid] = count, now + 10 * count
