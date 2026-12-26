"""Local-only recovery of Codex previews. Never accept a phone-supplied image path."""
import base64
from contextlib import contextmanager
from datetime import datetime
import hashlib
from html.parser import HTMLParser
import json
import os
from pathlib import Path
import re
import stat
import tempfile
import threading
import time
from urllib.parse import unquote, urlsplit

MIB = 1024 * 1024
LIMIT = 10 * MIB
MIME = {".css": "text/css", ".js": "application/javascript", ".mjs": "application/javascript",
        ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp",
        ".svg": "image/svg+xml", ".gif": "image/gif", ".woff": "font/woff", ".woff2": "font/woff2"}
CSS_URL = re.compile(r"""(?:url\(\s*|@import\s+)["']?([^"')\s]+)""", re.I)


class PreviewTooLarge(ValueError):
    pass


def preview_failure(error):
    # No exception strings, source paths or file names cross the relay.
    reason = ("large" if isinstance(error, PreviewTooLarge)
              else "denied" if isinstance(error, PermissionError)
              else "missing" if isinstance(error, FileNotFoundError)
              else "timeout" if isinstance(error, TimeoutError)
              else "unsupported")
    return dict(ok=False, reason=reason)


def encode(data):
    return base64.b64encode(data).decode("ascii")


def read(path, limit):
    flags = os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW
    with os.fdopen(os.open(path, flags), "rb") as f:
        st = os.fstat(f.fileno())
        if st.st_size > limit:
            raise PreviewTooLarge()
        if not stat.S_ISREG(st.st_mode):
            raise ValueError()
        data = f.read(limit+1)
        if len(data) != st.st_size:
            raise ValueError()
        return data, st.st_mtime


class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.refs = []

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag in ("img", "script", "source", "image"):
            self.refs.append(a.get("src") or a.get("href") or "")
        elif tag == "link" and a.get("rel") in ("stylesheet", "icon", "preload", "modulepreload"):
            self.refs.append(a.get("href") or "")


def bundle(path):
    raw, _ = read(path, 3*MIB)
    html = raw.decode("utf-8-sig")
    parser = Links()
    parser.feed(html)
    parser.close()
    root = path.parent
    todo = [(root, ref) for ref in parser.refs + CSS_URL.findall(html)]
    assets, seen, missing, used = [], set(), 0, len(raw)
    # Resolve only statically declared resources. A page cannot request a new Mac path at runtime.
    for index, (parent, ref) in enumerate(todo):
        if len(seen) >= 128 or index >= 512:
            missing += 1
            break
        if not ref or ref.startswith(("#", "data:")):
            continue
        try:
            link = urlsplit(ref)
            if link.scheme or link.netloc or link.path.startswith("/"):
                raise ValueError()
            src = parent / unquote(link.path)
            if src.is_symlink():
                raise ValueError()
            src = src.resolve()
            name = str(src.relative_to(root))
            if name in seen:
                continue
            seen.add(name)
            mime = MIME.get(src.suffix.lower())
            if not mime or any(p.startswith(".") for p in src.relative_to(root).parts):
                raise ValueError()
            content, _ = read(src, LIMIT-used)
            used += len(content)
            assets.append(dict(path=name, mime=mime, body=encode(content)))
            if mime == "text/css":
                todo.extend((src.parent, r) for r in CSS_URL.findall(content.decode("utf8", "replace")))
        except (OSError, ValueError, RuntimeError):
            missing += 1
    return dict(html=html, assets=assets, missing=missing)


class Index:
    def __init__(self):
        self.offset = 0
        self.inode = None
        self.images = {}
        self.cwd = None
        self.pages = set()

    def scan(self, file, tid):
        with file.open("rb") as f:
            st = os.fstat(f.fileno())
            if self.inode != st.st_ino or st.st_size < self.offset:
                self.__init__()
                self.inode = st.st_ino
            f.seek(self.offset)
            for line in f:
                if not line.endswith(b"\n"):
                    break
                self.offset += len(line)
                header = line[:900]
                if (b'"session_meta"' not in header and b'"ImageView"' not in header and
                        b'"ImageGeneration"' not in header and b'"assistant"' not in header):
                    continue
                try:
                    event = json.loads(line)
                    p = event["payload"]
                    if event["type"] == "session_meta" and p.get("id") == tid and p.get("cwd"):
                        self.cwd = Path(p["cwd"]).resolve()
                    if event["type"] == "event_msg" and p.get("type") == "item_completed" and p.get("thread_id", tid) == tid:
                        item = p["item"]
                        kind = item.get("type")
                        if kind in ("ImageView", "ImageGeneration"):
                            tag = "viewed_image" if kind == "ImageView" else "generated_image"
                            key = f"{tid}:{p['turn_id']}:{item['id']}:{tag}"
                            url = item.get("path") or item.get("saved_path")
                            if url and url.startswith("file:///"):
                                url = unquote(urlsplit(url).path)
                            if url and os.path.isabs(url):
                                when = datetime.fromisoformat(event["timestamp"]).timestamp() if event.get("timestamp") else None
                                self.images[hashlib.sha256(key.encode()).hexdigest()] = (Path(url), when)
                    if event["type"] == "response_item" and p.get("role") == "assistant":
                        for part in p.get("content", []):
                            if part.get("type") == "output_text":
                                for ref in re.findall(r'/(?:[^"<>\n\r\t]{1,2048}?)\.html?\b', part["text"], re.I):
                                    self.pages.add(unquote(ref))
                                    if ref.startswith("///"):
                                        self.pages.add(unquote(ref[2:]))
                except (KeyError, ValueError, AttributeError, TypeError):
                    continue


class PreviewStore:
    def __init__(self, codex, cache):
        self.codex, self.cache = codex.resolve(), cache
        self.indexes = {}
        self.files = {}
        self.guard = threading.Lock()
        self.locks = {}
        self.cache_lock = threading.Lock()
        self.cache.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.trim()

    def lock(self, tid):
        # A filesystem authorization prompt on one volume must not hold all
        # Mac image and page requests under a single mutex.
        with self.guard:
            return self.locks.setdefault(tid, threading.Lock())

    @contextmanager
    def access(self, tid, timeout):
        lock = self.lock(tid)
        if not lock.acquire(timeout=timeout):
            raise TimeoutError()
        try:
            yield
        finally:
            lock.release()

    def capture(self, idx, ref, cache):
        if ref not in idx.images:
            raise ValueError()
        path, when = idx.images[ref]
        data, modified = read(path, LIMIT)
        if not (data.startswith((b"\x89PNG\r\n\x1a\n", b"\xff\xd8\xff", b"GIF87a", b"GIF89a"))
                or data[:4] == b"RIFF" and data[8:12] == b"WEBP"):
            raise ValueError()
        changed = bool(when and modified > when + 1)
        with tempfile.NamedTemporaryFile(dir=self.cache, delete=False) as tmp:
            tmp.write(b"1" if changed else b"0")
            tmp.write(data)
        os.replace(tmp.name, cache)
        with self.cache_lock:
            self.trim()
        return data, changed

    def follow(self, tids):
        """Incremental local snapshots for live attachments only. Never upload proactively."""
        sessions = self.codex / "sessions"
        for tid in tids:
            if not re.fullmatch(r"[a-f0-9-]{36}", tid):
                continue
            try:
                file = self.files.get(tid)
                if file is None or not file.exists():
                    file = next(sessions.glob("*/*/*/rollout-*-" + tid + ".jsonl"), None)
                if not file or file.is_symlink() or not file.resolve().is_relative_to(sessions):
                    continue
                self.files[tid] = file
                with self.access(tid, 0):
                    idx = self.indexes.setdefault(tid, Index())
                    st = file.stat()
                    if idx.offset == st.st_size and idx.inode == st.st_ino:
                        continue
                    initial = idx.inode is None
                    before = set(idx.images)
                    idx.scan(file, tid)
                    for ref, (_, stamp) in idx.images.items():
                        if ref in before or (initial and (not stamp or time.time()-stamp > 60)):
                            continue
                        cache = self.cache / (tid + "-" + ref + ".bin")
                        if not cache.exists():
                            try:
                                self.capture(idx, ref, cache)
                            except (OSError, ValueError):
                                continue
            except (OSError, ValueError):
                continue

    def read(self, tid, kind, ref):
        if not re.fullmatch(r"[a-f0-9-]{36}", tid) or kind not in ("image", "html"):
            raise ValueError()
        if kind == "image" and not re.fullmatch("[0-9a-f]{64}", ref):
            raise ValueError()
        with self.access(tid, .55):
            if kind == "image":
                cache = self.cache / (tid + "-" + ref + ".bin")
                if cache.is_file() and time.time()-cache.stat().st_mtime < 7*86400:
                    saved, _ = read(cache, LIMIT+1)
                    return dict(body=encode(saved[1:]), changed=saved[:1] == b"1")
            sessions = self.codex / "sessions"
            file = next(sessions.glob("*/*/*/rollout-*-" + tid + ".jsonl"), None)
            if not file or file.is_symlink() or not file.resolve().is_relative_to(sessions):
                raise FileNotFoundError()
            idx = self.indexes.setdefault(tid, Index())
            idx.scan(file, tid)
            if kind == "image":
                data, changed = self.capture(idx, ref, cache)
                return dict(body=encode(data), changed=changed)
            if not ref.lower().endswith((".html", ".htm")) or ".." in Path(ref).parts or "://" in ref:
                raise ValueError()
            src = Path(ref)
            if not src.is_absolute():
                if not idx.cwd:
                    raise ValueError()
                src = idx.cwd / src
            target = src.resolve()
            if src.is_symlink() or target.suffix.lower() not in (".html", ".htm"):
                raise ValueError()
            if not idx.cwd or idx.cwd == Path("/") or not target.is_relative_to(idx.cwd):
                roots = [self.codex/"visualizations", Path.home()/"Downloads", Path("/tmp").resolve(),
                         Path(tempfile.gettempdir()).resolve()]
                if str(src) not in idx.pages or not any(target.is_relative_to(r) for r in roots):
                    raise ValueError()
            if (".codex" in target.parts and not target.is_relative_to(self.codex / "visualizations")
                    or any(p.startswith(".") and p != ".codex" for p in target.parts)):
                raise ValueError()
        return bundle(target)

    def trim(self):
        entries = [(p.stat(), p) for p in self.cache.glob("*.bin")]
        total = 0
        for st, path in sorted(entries, key=lambda e: e[0].st_mtime, reverse=True):
            total += st.st_size
            if total > 128*MIB or time.time()-st.st_mtime >= 7*86400:
                path.unlink(missing_ok=True)


class PreviewRelay:
    """Only hold in-flight responses. The authenticated worker supplies a one-use request key."""
    def __init__(self, wake=None):
        self.lock = threading.Lock()
        self.pending = {}
        self.wake = wake

    def ready(self):
        with self.lock:
            return any("job" in p for p in self.pending.values())

    def request(self, tid, kind, ref, timeout=28):
        key = os.urandom(16).hex()
        event = threading.Event()
        result = bytearray()
        with self.lock:
            if len(self.pending) >= 12:
                return None
            self.pending[key] = dict(event=event, data=result, job=dict(key=key, tid=tid, kind=kind, ref=ref))
        try:
            # Notify outside the relay mutex. The condition also checks ready().
            if self.wake:
                self.wake()
            return bytes(result) if event.wait(timeout) else None
        finally:
            with self.lock:
                self.pending.pop(key, None)

    def take(self):
        with self.lock:
            return [p.pop("job") for p in self.pending.values() if "job" in p]

    def accept(self, key, offset, last, chunk):
        with self.lock:
            p = self.pending.get(key)
            if not p or "job" in p or p["event"].is_set() or len(p["data"]) != offset:
                return False
            if len(chunk) + offset > 16*MIB:
                return False
            p["data"].extend(chunk)
            if last:
                p["event"].set()
            return True
