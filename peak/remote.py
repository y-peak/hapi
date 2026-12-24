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
    if kind in ("click", "doubleClick", "rightClick"):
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
    elif kind not in ("up", "down", "escape", "enter", "codex", "browser", "next", "save", "refresh",
                      "left", "right", "arrowUp", "arrowDown", "backspace", "tab", "undo", "lineStart", "lineEnd"):
        return None
    return cmd


class DesktopRelay:
    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.lock = threading.Lock()
        self.ready = threading.Condition(self.lock)
        self.reset()

    def reset(self):
        self.share = self.pin = None
        self.reason = None
        self.reason_until = 0
        self.finish = None
        self.control = False
        self.failures = []
        self.host_seen = 0
        self.drop()

    def unavailable(self, reason):
        # No identifiers, window names, OS errors, credentials or frames.
        self.reset()
        self.reason = reason
        self.reason_until = self.clock() + 43200

    def drop(self):
        self.client = None
        self.viewer_seen = 0
        self.frame = self.command = self.ack = None
        self.frames = {}
        self.recent = {}
        self.pending = None
        self.offer = self.answer = self.offer_key = self.reference = None
        self.direct = False
        self.relay_key = None
        self.video = []
        self.window = ""
        self.windows = []
        self.uploads = {}
        self.audio = {True: [], False: []}
        self.listen_until = self.mic_until = 0
        self.files = self.sound = self.virtual_mic = False

    def media(self, data, mac):
        # Secondary requests never keep a viewer alive or consume control commands.
        if not self.client or data.get("client") != self.client or data.get("share") != self.share:
            return dict(ok=False)
        op = data["op"]
        if mac and op == "avc":
            if (not self.relay_key or data.get("relayKey") != self.relay_key or self.direct or
                    data.get("window", "") != self.window):
                return dict(ok=False)
            packet, frame, key = data.get("video"), data.get("frame"), data.get("key")
            if (not identifier(frame) or not isinstance(key, bool) or not isinstance(packet, str) or
                    not 8 <= len(packet) <= 880000 or
                    not base64.b64decode(packet, validate=True).startswith(b"\x00\x00\x00\x01")):
                return dict(ok=False)
            # Only a single bounded, independently decodable group remains in memory.
            if key:
                self.video.clear()
            elif not self.video or len(self.video) >= 16 or sum(len(p["data"]) for p in self.video)+len(packet) > 1500000:
                return dict(ok=False)
            self.video.append(dict(id=frame,key=key,data=packet))
            self.ready.notify_all()
            self.frames[frame] = self.clock()
            self.frame = None
            return dict(ok=True)
        if mac and op == "frame":
            if data.get("window", "") != self.window:
                return dict(ok=False)
            self.publish(data)
            return dict(ok=True)
        if op == "audio" and self.sound:
            key = "speaker" if mac else "mic"
            chunk = data.get(key)
            if chunk is not None:
                if (not mac and (not self.control or not self.virtual_mic or self.window)) or not isinstance(chunk, str) or len(chunk) > 44000:
                    return dict(ok=False)
                if not re.fullmatch(r"[A-Za-z0-9+/]+={0,2}", chunk):
                    return dict(ok=False)
                if not mac:
                    self.mic_until = self.clock() + 1
                if not mac or self.listen_until > self.clock():
                    self.audio[mac].append((self.clock(), chunk))
                    self.audio[mac] = self.audio[mac][-4:]
            if not mac:
                self.listen_until = self.clock() + 1 if data.get("listen") is True else 0
            packets = [x for t,x in self.audio[not mac] if self.clock()-t < 0.65]
            self.audio[not mac] = []
            return dict(ok=True, **{"mic" if mac else "speaker": packets})
        if op != "file" or not self.files:
            return dict(ok=False)
        if "put" in data:
            if not mac and (not self.control or self.window):
                return dict(ok=False)
            i, count, name, uid, block = (data.get(k) for k in ("index","count","name","id","put"))
            if not (identifier(uid) and type(i) is int and type(count) is int and 0 <= i < count <= 128
                    and isinstance(name,str) and 0 < len(name) <= 200 and name.isprintable()
                    and not any(c in name for c in r"/\:") and not name.startswith(".")
                    and isinstance(block,str) and 0 < len(block) <= 131072):
                return dict(ok=False)
            try:
                base64.b64decode(block,validate=True)
            except ValueError:
                return dict(ok=False)
            current = self.uploads.get(mac)
            info = dict(name=name,id=uid,count=count)
            if i == 0:
                if current and len(current[1]) == current[0]["count"]:
                    return dict(ok=False)
                current = self.uploads[mac] = (info, [], self.clock())
            if not current or current[0] != info or len(current[1]) != i:
                return dict(ok=False)
            current[1].append(block)
            return dict(ok=True)
        current = self.uploads.get(not mac)
        if not current or len(current[1]) != current[0]["count"] or current[0]["id"] != data.get("get"):
            return dict(ok=False)
        if data.get("done") is True:
            del self.uploads[not mac]
            return dict(ok=True)
        i = data.get("index")
        if type(i) is not int or not 0 <= i < len(current[1]):
            return dict(ok=False)
        return dict(ok=True,data=current[1][i])

    def decorate(self, reply, mac):
        current = self.uploads.get(not mac)
        if self.files and current and len(current[1]) == current[0]["count"]:
            reply["incoming"] = current[0]
        reply.update(window=self.window)
        if mac:
            reply.update(direct=self.direct, listen=self.listen_until > self.clock(), mic=self.mic_until > self.clock())
            if self.relay_key:
                reply.update(relayKey=self.relay_key)
            if self.offer:
                reply.update(offer=self.offer, offerKey=self.offer_key)
        else:
            reply.update(files=self.files, sound=self.sound, windows=self.windows,virtualMic=self.virtual_mic)
            if self.answer:
                reply.update(answer=self.answer, offerKey=self.offer_key)
            if self.direct and self.reference in self.frames:
                reply["reference"] = self.reference
        return reply

    def publish(self, data):
        frame = data["frame"]
        if not identifier(frame):
            raise ValueError()
        if "image" in data:
            image = data["image"]
            if not isinstance(image,str) or len(image)>900000 or not base64.b64decode(image,validate=True).startswith(b"\xff\xd8"):
                raise ValueError()
            self.frame = dict(frame=frame,image=image)
        else:
            self.frame = None
        self.frames[frame] = self.clock()
        self.reference = None if "image" in data else frame

    def expire(self):
        now = self.clock()
        if self.share and self.finish is not None and now >= self.finish:
            self.unavailable("expired")
        elif self.share and now - self.host_seen >= 10:
            self.unavailable("offline")
        if self.reason and now >= self.reason_until:
            self.reason = None
        if now - self.viewer_seen >= 12:
            self.drop()
        self.uploads = {k:v for k,v in self.uploads.items() if now-v[2] < 180}
        self.frames = {k: v for k, v in self.frames.items() if now - v < 6}
        if self.frame and self.frame["frame"] not in self.frames:
            self.frame = None
        if self.pending and now - self.recent[self.pending] >= 6:
            self.ack = dict(ack=self.pending, result="unknown")
            self.command = self.pending = None
        if self.video and now - self.frames.get(self.video[0]["id"], -100) > 2.5:
            self.video.clear()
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
            if data.get("op") == "availability":
                reason = data.get("reason")
                if self.share or reason not in ("permission", "accessibility", "locked"):
                    return dict(ok=False)
                self.unavailable(reason)
                return dict(ok=True)
            share, pin = data["share"], data["pin"]
            if not identifier(share) or not re.fullmatch("[0-9]{8}", pin):
                raise ValueError()
            if data.get("op") in ("frame", "file", "audio", "avc"):
                return self.media(data, True)
            if data.get("stop"):
                if share == self.share:
                    reason = data.get("reason")
                    self.unavailable(reason if reason in ("locked", "sleep", "expired", "capture") else "stopped")
                return dict(watch=False)
            if share != self.share:
                self.reset()
                self.share, self.pin = share, pin
            self.host_seen = self.clock()
            remaining = data.get("remaining")
            if type(remaining) is int and 1 <= remaining <= 43200:
                self.finish = self.host_seen + remaining
            self.control = data.get("control") is True
            if not self.client:
                return dict(watch=False)
            if data.get("client") not in (None, self.client):
                return dict(watch=True, client=self.client)
            self.files = data.get("files") is True
            self.sound = data.get("sound") is True
            self.virtual_mic = data.get("virtualMic") is True
            if not self.files:
                self.uploads.clear()
            if not self.control:
                self.uploads.pop(False,None)
                self.audio[False].clear()
            if "windows" in data:
                self.windows = [dict(id=w["id"],name=w["name"][:100]) for w in data["windows"][:50]
                                if isinstance(w,dict) and re.fullmatch(r"d?[0-9]{1,10}",str(w.get("id",""))) and isinstance(w.get("name"),str)]
            if (self.offer and data.get("offerKey") == self.offer_key and
                    isinstance(data.get("answer"), str) and len(data["answer"]) <= 32768):
                self.answer = data["answer"]
            if ("frame" in data and data.get("window","") == self.window and
                    ("image" in data or data.get("offerKey") == self.offer_key)):
                self.publish(data)
            if self.pending and data.get("ack") == self.pending:
                result = data.get("result")
                self.ack = dict(ack=self.pending, result=result if result in
                                ("done", "stale", "denied", "missing", "failed") else "unknown")
                self.pending = None
            reply = dict(watch=True, client=self.client)
            if self.command and self.control and self.command["frame"] in self.frames:
                reply["command"] = self.command
            self.command = None  # Never replay a lost response.
            return self.decorate(reply, True)

    def video_stream(self, data, seconds=7):
        """A read-only subscription. Only control reads renew the viewer lease."""
        end = time.monotonic() + seconds
        after = data.get("afterVideo")
        while time.monotonic() < end:
            with self.ready:
                self.expire()
                if (not self.client or data.get("client") != self.client
                        or not self.share or data.get("share") != self.share or self.direct
                        or not self.relay_key or data.get("relayKey") != self.relay_key
                        or data.get("window") != self.window):
                    return
                start = next((i+1 for i, p in enumerate(self.video) if p["id"] == after), 0)
                batch = self.video[start:]
                if not batch:
                    self.ready.wait(.3)
                    continue
                after = batch[-1]["id"]
                packet = dict(video=batch, relayKey=self.relay_key)
            yield packet

    def phone(self, data, *, owner=False):
        with self.lock:
            self.expire()
            op = data.get("op")
            if op == "status":
                reply = dict(ok=True, online=bool(self.share), share=self.share, control=self.control)
                if owner and self.reason:
                    reply["reason"] = self.reason
                if owner and self.finish is not None:
                    reply["remaining"] = max(0, int(self.finish - self.clock()))
                return reply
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
            if op in ("audio", "file"):
                return self.media(data, False)
            if op == "view":
                window = data.get("window")
                if window != "" and not any(w["id"] == window for w in self.windows):
                    return dict(ok=False)
                self.offer = self.answer = self.offer_key = self.reference = None
                self.direct = False
                self.relay_key = None
                self.video.clear()
                self.window = window
                self.frame = self.command = self.pending = self.ack = None
                self.frames.clear()
                return dict(ok=True)
            if op == "command":
                if self.window or not self.control or data.get("frame") not in self.frames or not identifier(data.get("id")):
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
            if "offer" in data and isinstance(data["offer"],str) and len(data["offer"]) <= 32768:
                key = data.get("offerKey")
                if key is not None and not identifier(key):
                    return dict(ok=False)
                if data.get("window","") == self.window and (data["offer"] != self.offer or key != self.offer_key):
                    self.offer, self.offer_key, self.answer = data["offer"], key, None
                    self.reference = None
            current = data.get("window", "") == self.window
            self.direct = current and data.get("direct") is True
            key = data.get("offerKey")
            relay = key if current and not self.direct and data.get("avc") is True and identifier(key) else None
            if self.relay_key != relay:
                self.video.clear()
                self.relay_key = relay
            reply = dict(ok=True, control=self.control and not self.window)
            if self.relay_key and data.get("stream") is True:
                reply["stream"] = True
            elif self.relay_key and self.video:
                after = data.get("afterVideo")
                start = next((i+1 for i,p in enumerate(self.video) if p["id"] == after), 0)
                if start < len(self.video):
                    reply.update(video=self.video[start:],relayKey=self.relay_key)
            elif not self.direct and self.frame and self.frame["frame"] != data.get("after"):
                reply.update(self.frame)
            if self.ack:
                reply.update(self.ack)
            return self.decorate(reply, False)
