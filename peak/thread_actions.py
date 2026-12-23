"""Native Codex sidebar operations. All writes go through the app server."""
import json
import sqlite3
from functools import lru_cache
from pathlib import Path
import time
import uuid

# Built-in section, stable across Codex profiles (unlike a localized display name).
PINNED = "01984de2-8f74-7c91-a3b2-5c5e937cf318"
OPERATIONS = {"rename", "move", "create-section", "fork"}


@lru_cache(maxsize=4096)
def _fork_source(root, tid, rollout):
    # thread/list omits forkedFromId. Only inspect the immutable local session
    # header, never a turn. Cache the ID, not the header or the transcript.
    path = Path(rollout).resolve()
    if not path.is_relative_to(root / "sessions") and not path.is_relative_to(root / "archived_sessions"):
        return None
    if not path.name.endswith(f"-{tid}.jsonl") or not path.is_file():
        raise ValueError("missing rollout")
    with path.open("rb") as f:
        entry = json.loads(f.readline(1024 * 1024))
    data = entry["payload"]
    if entry["type"] == "session_meta" and data["id"] == tid:
        return data.get("forked_from_id")


def fork_parents(codex, rows):
    root = codex.resolve()
    parents = set()
    for tid, path in rows:
        try:
            parent = _fork_source(root, tid, path)
            if parent:
                parents.add(str(uuid.UUID(parent)))
        except (OSError, KeyError, ValueError, TypeError, AttributeError, RuntimeError):
            # Incomplete/new rollouts are retried. Native delete is still authoritative.
            continue
    return parents


def snapshot(codex):
    with sqlite3.connect((codex / "state_5.sqlite").as_uri() + "?mode=ro", uri=True) as db:
        db.execute("BEGIN")
        sections = [dict(id=sid, name=name, pinned=sid == PINNED)
                    for sid, name in db.execute("SELECT id,name FROM thread_sections ORDER BY id")]
        # Keep projects separate from sections (pin / move destinations).
        # Only names and IDs go to the Hub, never a source folder.
        projects = [dict(id=pid, name=name) for pid, name in db.execute(
            "SELECT id,name FROM projects ORDER BY position,id")]
        rows = db.execute("""SELECT id,coalesce(nullif(name,''),title),thread_section_id,section_position,project_id
            FROM threads WHERE archived=0 AND agent_path IS NULL AND attached_thread_parent_id IS NULL
            AND source IN ('vscode','cli','exec','appServer') ORDER BY updated_at DESC""")
        titles, locations = {}, {}
        for tid, label, section, position, project in rows:
            tid = str(uuid.UUID(tid))
            titles[tid] = " ".join((label or "").split())[:80] or "未命名 " + tid[-6:]
            if section:
                locations[tid] = dict(sectionId=section, position=position)
            if project:
                locations.setdefault(tid, {})["projectId"] = project
        # Archived branches can still require their original history.
        parents = fork_parents(codex, db.execute("SELECT id,rollout_path FROM threads"))
        for tid in parents.intersection(titles):
            locations.setdefault(tid, {})["hasFork"] = True
        return titles, dict(sections=sections, projects=projects, locations=locations)


def organize(payload, call, attach, codex):
    titles, sidebar = snapshot(codex)
    tid, op, value = payload["tid"], payload["op"], payload["value"].strip()
    if tid not in titles or op not in OPERATIONS:
        return dict(ok=False, error="会话已变更，请刷新")
    if op in ("rename", "create-section") and (
            not value or len(value) > (80 if op == "rename" else 40) or any(ord(c) < 32 for c in value)):
        return dict(ok=False, error="请输入有效名称")
    if op == "rename":
        call("thread/name/set", dict(threadId=tid, name=value))
        return dict(ok=True)
    if op in ("move", "create-section"):
        sections = sidebar["sections"]
        current = sidebar["locations"].get(tid, {}).get("sectionId", "")
        if current != payload["from"]:
            return dict(ok=False, error="会话所在分区已改变，请刷新")
        if op == "create-section":
            if any(s["name"].casefold() == value.casefold() for s in sections) or value in ("置顶", "最近"):
                return dict(ok=False, error="分区名称已存在")
            value = call("threadSection/create", dict(name=value))["section"]["id"]
        elif value and value not in {s["id"] for s in sections}:
            return dict(ok=False, error="分区已不存在，请刷新")
        try:
            if value != current:
                call("thread/section/move", dict(threadId=tid, sectionId=value or None))
        except Exception:
            if op == "create-section":
                return dict(ok=False, error="已创建分区，请刷新后再移动会话")
            raise
        return dict(ok=True)

    # Keep history local until the selected child is explicitly attached. Never
    # resume or send a message to the source, or automatically continue a goal.
    child = call("thread/fork", dict(threadId=tid, excludeTurns=True, ephemeral=False,
                                     deferGoalContinuation=True))["thread"]
    cid = str(uuid.UUID(child["id"]))
    if cid == tid or child.get("forkedFromId") != tid:
        raise ValueError("fork identity")
    from memory_policy import initialize
    if failure := initialize(payload, cid):
        return failure
    try:
        label = titles[tid][:64] + time.strftime(" · 分支 %H:%M:%S")
        call("thread/name/set", dict(threadId=cid, name=label))
        deadline = time.monotonic() + 5
        while cid not in snapshot(codex)[0] and time.monotonic() < deadline:
            time.sleep(.1)
        if cid in snapshot(codex)[0]:
            result = attach(cid)
            if result.get("ok"):
                return result
    except Exception:
        pass
    return dict(ok=False, error="分支已在 Mac 创建，请刷新列表并恢复新分支")
