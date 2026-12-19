"""Resolve phone selections against native Codex projects on this Mac."""
from pathlib import Path
import hashlib
import time
import uuid

HOME = Path.home()
BASE = HOME / "Documents/Codex"


def valid(name):
    return (isinstance(name, str) and bool(name.strip()) and len(name.encode()) <= 255
            and not name.startswith(".") and not any(c in "/:\\" or ord(c) < 32 for c in name))


def local(path):
    try:
        return (path.is_relative_to(HOME) and path != HOME and path.is_dir()
                and all(valid(part) for part in path.relative_to(HOME).parts)
                and path.relative_to(HOME).parts[0] != "Library"
                and path.resolve(strict=True) == path and path.stat().st_dev == HOME.stat().st_dev)
    except (OSError, RuntimeError):
        return False


def roots(call):
    result = {"": (BASE, None, "普通对话")}
    cursor = None
    while True:
        page = call("project/list", dict(cursor=cursor, limit=100))
        for project in page["data"]:
            for row in project["roots"]:
                path = Path(row["path"])
                if local(path):
                    token = hashlib.sha256((project["id"] + str(path)).encode()).hexdigest()
                    result[token] = (path, project["id"], project["name"])
        cursor = page.get("nextCursor")
        if not cursor:
            return result


def workspace(payload, call, attach):
    op = payload["op"]
    options = roots(call)
    root = payload.get("root", "")
    rel = payload.get("path", "")
    parts = rel.split("/") if rel else []
    if root not in options or not all(map(valid, parts)):
        return dict(ok=False, error="目录已变更，请刷新项目")
    base, project, title = options[root]
    path = base.joinpath(*parts)
    if not local(path):
        return dict(ok=False, error="只允许访问本机工作目录，请刷新项目")
    name = payload.get("name", "").strip()
    if op in ("folder", "project") and not valid(name):
        return dict(ok=False, error="请输入有效名称，不能以点开头或包含路径分隔符")
    if op == "folder":
        path = path / name
        try:
            path.mkdir(mode=0o700)
        except FileExistsError:
            return dict(ok=False, error="该名称已存在")
        rel = str(path.relative_to(base))
    elif op == "project":
        if project or not parts or any(p == path for p, _, _ in options.values()):
            return dict(ok=False, error="请在普通目录下选择尚未绑定的子目录")
        created = call("project/create", dict(name=name, roots=[dict(path=str(path))],
                       idempotencyKey=str(uuid.UUID(payload["key"]))))["project"]
        options = roots(call)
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
    names = sorted((p.name for p in path.iterdir() if valid(p.name) and local(p)), key=str.casefold)
    return dict(ok=True, root=root, path=rel, label="~/" + str(path.relative_to(HOME)),
                folders=names[:500], more=len(names) > 500,
                projects=[dict(id=k, name=n, label="~/" + str(p.relative_to(HOME)))
                          for k, (p, _, n) in options.items() if k])
