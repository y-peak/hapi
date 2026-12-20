"""Single-user desktop relay. One volatile viewer, one expiring command, no history."""
import base64
import hmac
import re
import threading
import time


def identifier(value):
    return isinstance(value, str) and re.fullmatch("[a-f0-9]{32}", value) is not None


def clean_command(data):
    kind = data.get("kind")
    cmd = {k: data[k] for k in ("id", "frame", "kind")}
    if kind == "click":
        for name in ("x", "y"):
            n = data.get(name)
            if type(n) not in (float, int) or not 0 <= n <= 1:
                return None
            cmd[name] = n
    elif kind == "type":
        text = data.get("text")
        if not isinstance(text, str) or not 0 < len(text) <= 2000 or not text.isprintable():
            return None
        cmd["text"] = text
    elif kind not in ("up", "down", "escape", "enter", "codex", "browser", "next", "save", "refresh"):
        return None
    return cmd


class DesktopRelay:
    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.lock = threading.Lock()
        self.reset()

    def reset(self):
        self.share = self.pin = None
        self.control = False
        self.failures = []
        self.host_seen = 0
        self.drop()

    def drop(self):
        self.client = None
        self.viewer_seen = 0
        self.frame = self.command = self.ack = None
        self.frames = {}
        self.recent = {}
        self.pending = None

    def expire(self):
        now = self.clock()
        if now - self.host_seen >= 10:
            self.reset()
        if now - self.viewer_seen >= 12:
            self.drop()
        self.frames = {k: v for k, v in self.frames.items() if now - v < 6}
        if self.frame and self.frame["frame"] not in self.frames:
            self.frame = None
        if self.pending and now - self.recent[self.pending] >= 6:
            self.ack = dict(ack=self.pending, result="unknown")
            self.command = self.pending = None
        self.recent = {k: v for k, v in self.recent.items() if now - v < 60}
        self.failures = [v for v in self.failures if now - v < 90]

    def sweep(self):
        while True:
            time.sleep(3)
            with self.lock:
                self.expire()

    def mac(self, data):
        with self.lock:
            self.expire()
            share, pin = data["share"], data["pin"]
            if not identifier(share) or not re.fullmatch("[0-9]{8}", pin):
                raise ValueError()
            if data.get("stop"):
                if share == self.share:
                    self.reset()
                return dict(watch=False)
            if share != self.share:
                self.reset()
                self.share, self.pin = share, pin
            self.host_seen = self.clock()
            self.control = data.get("control") is True
            if not self.client:
                return dict(watch=False)
            if data.get("client") not in (None, self.client):
                return dict(watch=True, client=self.client)
            if "image" in data:
                image, frame = data["image"], data["frame"]
                if not identifier(frame) or not isinstance(image, str) or len(image) > 900000:
                    raise ValueError()
                if not base64.b64decode(image, validate=True).startswith(b"\xff\xd8"):
                    raise ValueError()
                self.frames[frame] = self.clock()
                self.frame = dict(frame=frame, image=image)
            if self.pending and data.get("ack") == self.pending:
                result = data.get("result")
                self.ack = dict(ack=self.pending, result=result if result in
                                ("done", "stale", "denied", "missing", "failed") else "unknown")
                self.pending = None
            reply = dict(watch=True, client=self.client)
            if self.command and self.control and self.command["frame"] in self.frames:
                reply["command"] = self.command
            self.command = None  # Never replay a lost response.
            return reply

    def phone(self, data, *, owner=False):
        with self.lock:
            self.expire()
            op = data.get("op")
            if op == "status":
                return dict(ok=True, online=bool(self.share), share=self.share, control=self.control)
            if not self.share or self.share != data.get("share") or not identifier(data.get("client")):
                return dict(ok=False, error="Mac 共享已关闭，请重新连接")
            if op == "join" and not owner:
                return dict(ok=False, error="需要 Hub 主账号")
            if op == "join" and "pin" in data:
                # Existing .43 clients still send a code. New clients use the verified owner.
                if len(self.failures) >= 5:
                    return dict(ok=False, error="尝试次数过多，请 90 秒后重试")
                if not hmac.compare_digest(self.pin, str(data.get("pin", ""))):
                    self.failures.append(self.clock())
                    return dict(ok=False, error="请核对 Mac 上的连接码")
            if op == "join":
                if self.client and self.client != data["client"]:
                    return dict(ok=False, error="另一台手机正在查看，断开后再试")
                self.client = data["client"]
            if self.client != data["client"]:
                return dict(ok=False, error="连接已过期，请重新连接")
            if op == "leave":
                self.drop()
                return dict(ok=True)
            if op == "command":
                if not self.control or data.get("frame") not in self.frames or not identifier(data.get("id")):
                    return dict(ok=False, error="无法控制，请检查权限并等待新画面")
                if data["id"] in self.recent:
                    return dict(ok=True)
                if self.pending or len(self.recent) >= 120:
                    return dict(ok=False, error="请等待上一步操作完成")
                cmd = clean_command(data)
                if not cmd:
                    return dict(ok=False, error="不支持这条指令")
                self.command = cmd
                self.pending = cmd["id"]
                self.recent[self.pending] = self.clock()
                return dict(ok=True)
            if op not in ("join", "read"):
                raise ValueError()
            self.viewer_seen = self.clock()
            reply = dict(ok=True, control=self.control)
            if self.frame and self.frame["frame"] != data.get("after"):
                reply.update(self.frame)
            if self.ack:
                reply.update(self.ack)
            return reply
