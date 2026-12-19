"""Resolve phone selections against native Codex projects on this Mac."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor, TimeoutError
import hashlib
import os
import time
import uuid

HOME = Path.home()
BASE = HOME / "Documents/Codex"


def valid(name):
    return (isinstance(name, str) and bool(name.strip()) and len(name.encode()) <= 255
            and not name.startswith(".") and not any(c in "/:\\" or ord(c) < 32 for c in name))


def volumes():
    try:
        return [v for v in Path("/Volumes").iterdir()
                if valid(v.name) and not v.is_symlink() and v.is_mount()]
    except OSError:
        return []


def local(path, disks=None):
    try:
        parent = HOME if path.is_relative_to(HOME) else next(
            (v for v in (volumes() if disks is None else disks) if path.is_relative_to(v)), None)
        if not parent:
            return False
        parts = path.relative_to(parent).parts
        return (all(valid(part) for part in parts)
                and (not parts or parts[0].casefold() not in {"library", "system", "private"})
                and path.is_dir() and path.resolve(strict=True) == path
                and path.stat().st_dev == parent.stat().st_dev
                and os.access(path, os.R_OK | os.X_OK))
    except (OSError, RuntimeError):
        return False


def display_path(path):
    return str(Path("~") / path.relative_to(HOME)) if path.is_relative_to(HOME) else str(path)


def roots(call, disks):
    result = {"": (BASE, None, "Codex"), "home": (HOME, None, "个人文件夹")}
    for k, name in [("Documents", "文稿"), ("Desktop", "桌面"), ("Downloads", "下载")]:
        if local(HOME / k, disks):
            result[k] = (HOME / k, None, name)
    for disk in disks:
        token = "volume-" + hashlib.sha256(str(disk).encode()).hexdigest()
        result[token] = (disk, None, disk.name)
        github = disk / "01-Workspace/GitHub"
        if local(github, disks):
            result[token + "-git"] = (github, None, "GitHub · " + disk.name)
    cursor = None
    while True:
        page = call("project/list", dict(cursor=cursor, limit=100))
        for project in page["data"]:
            for row in project["roots"]:
                path = Path(row["path"])
                if local(path, disks) and path not in [HOME, *disks]:
                    token = hashlib.sha256((project["id"] + str(path)).encode()).hexdigest()
                    result[token] = (path, project["id"], project["name"])
        cursor = page.get("nextCursor")
        if not cursor:
            return result


# macOS may leave opendir waiting for a user privacy decision. Bound the
# wait in the worker and reuse an outstanding scan instead of stacking prompts.
_scans = ThreadPoolExecutor(max_workers=3, thread_name_prefix="peak-folder")
_pending = {}


def scan(path, disks):
    return sorted((p.name for p in path.iterdir() if valid(p.name) and local(p, disks)), key=str.casefold)


def children(path, disks, timeout=6):
    for key, task in list(_pending.items()):
        if task.done():
            _pending.pop(key)
    if path not in _pending:
        if len(_pending) >= 3:
            raise TimeoutError
        _pending[path] = _scans.submit(scan, path, disks)
    task = _pending[path]
    try:
        return task.result(timeout=timeout)
    finally:
        if task.done():
            _pending.pop(path, None)


def workspace(payload, call, attach):
    op = payload["op"]
    disks = volumes()
    options = roots(call, disks)
    root = payload.get("root", "")
    rel = payload.get("path", "")
    parts = rel.split("/") if rel else []
    if root not in options or not all(map(valid, parts)):
        return dict(ok=False, error="目录已变更，请刷新项目")
    base, project, title = options[root]
    path = base.joinpath(*parts)
    if not local(path, disks):
        return dict(ok=False, error="只允许访问本机工作目录，请刷新项目")
    name = payload.get("name", "").strip()
    if op in ("folder", "project") and not valid(name):
        return dict(ok=False, error="请输入有效名称，不能以点开头或包含路径分隔符")
    if op in ("start", "project") and path in [HOME, *disks]:
        return dict(ok=False, error="请选择具体工作文件夹")
    if op == "folder":
        path = path / name
        try:
            path.mkdir(mode=0o700)
        except FileExistsError:
            return dict(ok=False, error="该名称已存在")
        rel = str(path.relative_to(base))
    elif op == "project":
        if project or any(pid and p == path for p, pid, _ in options.values()):
            return dict(ok=False, error="这个目录已有项目，请从项目列表选择")
        created = call("project/create", dict(name=name, roots=[dict(path=str(path))],
                       idempotencyKey=str(uuid.UUID(payload["key"]))))["project"]
        options = roots(call, disks)
        root = next(k for k, (p, pid, _) in options.items() if pid == created["id"] and p == path)
        rel = ""
    elif op == "start":
        args = dict(cwd=str(path), ephemeral=False)
        if project:
            args["projectId"] = project
        thread = call("thread/start", args)["thread"]
        if thread.get("projectId") != project or Path(thread["cwd"]) != path:
            raise ValueError("workspace mismatch")
        tid = str(uuid.UUID(thread["id"]))
        # A fresh thread is readable while still lacking a resumable rollout.
        # Naming it persists the thread without a synthetic prompt or model call.
        label = (title if project else path.name)[:48]
        call("thread/name/set", dict(threadId=tid, name=f"{label} · {time.strftime('%m/%d %H:%M:%S')}"))
        deadline = time.monotonic() + 5
        while not thread.get("path") or not Path(thread["path"]).is_file():
            if time.monotonic() >= deadline:
                return dict(ok=False, error="Mac 正在保存新对话，请刷新后从列表恢复")
            time.sleep(.1)
            thread = call("thread/read", dict(threadId=tid, includeTurns=False))["thread"]
        return attach(tid)
    elif op != "list":
        raise ValueError("operation")
    try:
        names = children(path, disks) if op == "list" else []
    except TimeoutError:
        return dict(ok=False, error="读取超时，请在 Mac 确认文件夹访问权限后重试")
    except PermissionError:
        return dict(ok=False, error="Mac 未允许访问这个目录，请检查系统的文件夹权限")
    return dict(ok=True, root=root, path=rel, label=display_path(path),
                selectable=path not in [HOME, *disks], folders=names[:3000], more=len(names) > 3000,
                locations=[dict(id=k, name=n, label=display_path(p))
                           for k, (p, pid, n) in options.items() if not pid],
                projects=[dict(id=k, name=n, label=display_path(p))
                          for k, (p, pid, n) in options.items() if pid])
