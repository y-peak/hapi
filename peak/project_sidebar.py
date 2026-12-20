"""Bridge native app-server IDs to the Mac desktop's local project catalogue."""

from contextlib import closing, contextmanager
import json
import sqlite3
import time

ORDER = "unified-sidebar-project-order-v1"
MAPPING = "app-server-project-id-by-legacy-project-id-by-host"


class SidebarError(Exception):
    pass


@contextmanager
def settings(home, *, write=False):
    path = home / ".codex" / ".codex-global-state.sqlite"
    if path.is_symlink() or not path.is_file():
        raise SidebarError("请先在 Mac 打开 ChatGPT 初始化项目栏")
    try:
        mode = "rw" if write else "ro"
        with closing(sqlite3.connect(path.as_uri() + "?mode=" + mode, uri=True, timeout=2)) as db, db:
            db.execute("BEGIN IMMEDIATE" if write else "BEGIN")
            if db.execute("PRAGMA user_version").fetchone()[0] != 1:
                raise SidebarError("Mac 项目栏格式已变更，请更新同步服务")

            def read(key, kind=dict, scope="global"):
                row = db.execute("SELECT value FROM settings WHERE scope=? AND key=?", (scope, key)).fetchone()
                value = json.loads(row[0]) if row else kind()
                if not isinstance(value, kind):
                    raise SidebarError("Mac 项目栏格式异常，已停止登记")
                return value

            def save(key, value, scope="global"):
                db.execute("""INSERT INTO settings(scope,key,value) VALUES(?,?,?)
                    ON CONFLICT(scope,key) DO UPDATE SET value=excluded.value""",
                           (scope, key, json.dumps(value, ensure_ascii=False, separators=(",", ":"))))

            mapping = read(MAPPING).get("local:" + str(path.parent), {})
            projects = read("local-projects")
            if not isinstance(mapping, dict) or not all(isinstance(v, str) for v in mapping.values()):
                raise SidebarError("Mac 项目映射异常，已停止登记")
            if any(
                not isinstance(p, dict) or p.get("id") != k or not isinstance(p.get("rootPaths"), list)
                or not all(isinstance(r, str) for r in p["rootPaths"])
                for k, p in projects.items()
            ):
                raise SidebarError("Mac 项目索引异常，已停止登记")
            yield projects, mapping, read, save, db
    except (sqlite3.Error, OSError, ValueError) as exc:
        raise SidebarError("Mac 项目栏暂时不可用，请稍后重试") from exc


def registered(home):
    with settings(home) as (projects, mapping, _, _, _):
        return {root: mapping.get(key, key) for key, p in projects.items() for root in p["rootPaths"]}


def register(home, project, thread_id=None):
    """Add only the requested project or fresh thread. Never replace an existing binding."""
    pid = project["id"]
    paths = [r["path"] for r in project["roots"]]
    with settings(home, write=True) as (projects, mapping, read, save, db):
        candidates = [key for key in projects if mapping.get(key, key) == pid]
        if len(candidates) > 1:
            raise SidebarError("Mac 项目对应多条登记，请检查项目栏")
        if candidates:
            key = candidates[0]
            if projects[key]["rootPaths"] != paths:
                raise SidebarError("Mac 项目目录已变更，请刷新")
        else:
            if (pid in projects or pid in mapping or pid in mapping.values() or len(paths) != 1
                    or any(paths[0] in p["rootPaths"] for p in projects.values())):
                raise SidebarError("Mac 已有其他项目使用这个目录，请刷新")
            key = pid
            now = int(time.time() * 1000)
            projects[key] = dict(id=key, name=project["name"], rootPaths=paths,
                                 createdAt=project.get("createdAt", now // 1000) * 1000,
                                 updatedAt=project.get("updatedAt", now // 1000) * 1000)
            save("local-projects", projects)
            # Preserve existing ordering and expansion preferences. Never guess
            # which account owns the sidebar on a multi-profile installation.
            scopes = db.execute("""SELECT scope FROM settings
                WHERE key=? AND scope LIKE 'electron-owner-atoms:%'""", (ORDER,)).fetchall()
            if len(scopes) == 1:
                scope = scopes[0][0]
                order = read(ORDER, list, scope)
                entry = "codex:project:" + key
                if entry not in order:
                    save(ORDER, [entry, *order], scope)

        order = read("project-order", list)
        if key not in order:
            save("project-order", [key, *order])
        if thread_id is None:
            return
        assignments = read("thread-project-assignments")
        hosts = read("thread-project-membership-host-ids")
        assignment = dict(projectKind="local", projectId=key)
        if (assignments.get(thread_id, assignment) != assignment or hosts.get(thread_id, "local") != "local"
                or thread_id in read("projectless-thread-ids", list)):
            raise SidebarError("会话已有其他归属，已保留原设置")
        if thread_id not in assignments:
            assignments[thread_id] = assignment
            save("thread-project-assignments", assignments)
        if thread_id not in hosts:
            hosts[thread_id] = "local"
            save("thread-project-membership-host-ids", hosts)
