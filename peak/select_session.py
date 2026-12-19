import json
from api import api, bearer, cfg, sp
import pathlib
import os
import sqlite3
import uuid
import time
import shutil
import fcntl
import re

P = pathlib.Path
home = P.home()
base = home / ".hapi/peak"
hapi = str(home / ".local/bin/hapi")
sock = home / ".codex/app-server-control/app-server-control.sock"


def note(msg):
    sp.run(
        [
            "osascript",
            "-e",
            "on run argv",
            "-e",
            'display dialog (item 1 of argv) with title "Peak Remote" buttons {"好"} default button 1',
            "-e",
            "end run",
            msg,
        ]
    )


def loaded():
    data = sp.check_output(
        [hapi, "attach", "--socket", str(sock), "--list"], text=True, timeout=35
    )
    return [json.loads(x) for x in data.splitlines() if x.startswith("{")]


def connect(row):
    tid = str(uuid.UUID(row["threadId"]))
    root = base / tid
    root.mkdir(mode=0o700, exist_ok=True)
    sidfile = root / "session"
    if sidfile.exists():
        sid = sidfile.read_text().strip()
        status = sp.check_output(
            [
                "curl",
                "-sS",
                "--max-time",
                "10",
                "-o",
                "/dev/null",
                "-w",
                "%{http_code}",
                cfg["apiUrl"] + "/api/sessions/" + sid,
                "-H",
                "@-",
            ],
            input=("Authorization: Bearer " + bearer + "\n").encode(),
        ).decode()
        if status == "200":
            s = api("sessions/" + sid)["session"]
            if s["active"]:
                return "这段对话已连接，直接在手机上打开即可。"
        elif status == "404":
            sidfile.unlink()
        else:
            raise ValueError(status)
    if not sidfile.exists():
        new = root / uuid.uuid4().hex
        new.mkdir(mode=0o700)
        shutil.copyfile(home / ".hapi/settings.json", new / "settings.json")
        (root / "current").write_text(new.name)
    view = root / (root / "current").read_text()
    log = view / "connect.log"
    with open(log, "w") as f:
        p = sp.Popen(
            [hapi, "attach", tid, "--socket", str(sock)],
            env=dict(os.environ, HAPI_HOME=str(view)),
            stdin=sp.DEVNULL,
            stdout=f,
            stderr=sp.STDOUT,
            start_new_session=True,
            cwd=home,
        )
    for _ in range(120):
        m = re.search(r"Attached HAPI session: ([a-f0-9-]{36})", log.read_text())
        if m and p.poll() is None:
            sidfile.write_text(str(uuid.UUID(m[1])))
            return "已连接这一段对话。请在手机刷新会话列表。"
        if p.poll() is not None:
            break
        time.sleep(0.25)
    return "暂时无法确认连接，请检查手机列表。诊断文件位于 " + str(log)


def main():
    lock = open(base / "lock", "w")
    fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    items = loaded()
    if not items:
        return note(
            "还没有可选的 Codex 会话。请完全退出并重新打开 ChatGPT，再打开想同步的 Codex 对话。"
        )
    db = sqlite3.connect(
        "file:" + str(home / ".codex/state_5.sqlite") + "?mode=ro", uri=True
    )
    labels = []
    for i, row in enumerate(items):
        title = db.execute(
            "select title from threads where id=?", (row["threadId"],)
        ).fetchone()
        label = " ".join(
            str(row.get("name") or (title and title[0]) or row["cwd"]).split()
        )[:60]
        labels.append(f"{i + 1}. {label}  ·  {row['threadId'][-6:]}")
    script = 'on run argv\nset picked to choose from list argv with title "Peak Remote" with prompt "只同步选中的对话。历史消息和工具输出将保存到个人服务器。" OK button name "同步到手机" cancel button name "取消"\nif picked is false then return ""\nreturn item 1 of picked\nend run'
    picked = sp.check_output(["osascript", "-e", script, *labels], text=True).strip()
    if picked:
        note(connect(items[labels.index(picked)]))


if __name__ == "__main__":
    try:
        main()
    except Exception:
        note(
            "连接失败。请确认网络正常，ChatGPT 已重新打开，并且没有其他选择窗口正在运行。"
        )
