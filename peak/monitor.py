"""Local Codex counters. Never send rollout content, local paths or tool arguments."""
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
import shutil
import time

ZONE = timezone(timedelta(hours=8))
FIELDS = ("input_tokens", "cached_input_tokens", "output_tokens", "reasoning_output_tokens")
TOOLS = {"CommandExecution", "McpToolCall", "FileChange", "ImageView", "WebSearch",
         "DynamicToolCall", "CollabAgentToolCall"}


def seconds(ts):
    return datetime.fromisoformat(ts).timestamp()


def duration(ranges, start, end):
    # Parallel tools share wall time.
    total = 0
    for a, b in sorted(ranges):
        left, right = max(a, start), min(b, end)
        if right > left:
            total += right - left
            start = right
    return total


class Rollout:
    def __init__(self, tid):
        self.tid = tid
        self.inode = None
        self.offset = 0
        self.seen = set()
        self.days = {}
        self.timings = deque(maxlen=500)
        self.last = None
        self.tier = None
        self.errors = 0

    def read(self, path):
        with path.open("rb") as stream:
            st = os.fstat(stream.fileno())
            if st.st_ino != self.inode or st.st_size < self.offset:
                self.__init__(self.tid)
                self.inode = st.st_ino
            stream.seek(self.offset)
            for line in stream:
                if not line.endswith(b"\n"):
                    break
                self.offset += len(line)
                # Skip tool output and large unrelated records without decoding them.
                if not any(tag in line[:150] for tag in (b'"event_msg"', b'"turn_context"',
                                                         b'"token_usage_record"', b'"response_item"')):
                    continue
                if b'"response_item"' in line[:150] and b'_call' not in line[:220]:
                    continue
                try:
                    event = json.loads(line)
                    self.add(event["type"], event["payload"], seconds(event["timestamp"]))
                except (ValueError, TypeError, KeyError, AttributeError, OverflowError):
                    self.errors += 1

    def add(self, kind, p, stamp):
        tag = p.get("type")
        if kind == "event_msg" and tag == "thread_settings_applied":
            tier = p["thread_settings"].get("service_tier")
            self.tier = "fast" if tier == "priority" else "standard" if tier in ("default", None) else None
            return
        if kind == "event_msg" and tag == "task_started":
            self.last = dict(turn=p["turn_id"], start=stamp, end=None, last=stamp, spans=[],
                             model="", effort="", mode=self.tier, pending=set(), output=0,
                             responses=0, first=None, samples=deque(maxlen=16), previous=stamp)
            return
        t = self.last
        if kind == "token_usage_record":
            if p.get("thread_id") != self.tid or not p.get("response_id") or p["response_id"] in self.seen:
                return
            model = str(p.get("model") or "")[:80]
            nums = [p["usage"].get(k, 0) for k in FIELDS]
            if not all(type(x) is int and x >= 0 for x in nums) or nums[1] > nums[0]:
                return
            self.seen.add(p["response_id"])
            day = datetime.fromtimestamp(stamp, ZONE).date().isoformat()
            row = self.days.setdefault((day, model), [0, 0, 0, 0, 0, set()])
            for i, count in enumerate(nums):
                row[i] += count
            row[4] += 1
            row[5].add(p.get("turn_id"))
            if not t or p.get("turn_id") != t["turn"]:
                return
            t["model"] = model
            t["responses"] += 1
            t["output"] += nums[2]
            elapsed = stamp - t["previous"] - duration(t["spans"], t["previous"], stamp)
            if elapsed >= .15 and nums[2]:
                t["samples"].append(round(nums[2] / elapsed, 1))
            t["previous"] = t["last"] = stamp
        elif not t or t["end"] or p.get("turn_id", t["turn"]) != t["turn"]:
            return
        elif kind == "turn_context":
            t.update(model=str(p.get("model") or "")[:80], effort=str(p.get("effort") or "")[:20])
        elif kind == "response_item" and p.get("call_id"):
            if tag in ("function_call", "custom_tool_call"):
                t["pending"].add(p["call_id"])
            elif tag in ("function_call_output", "custom_tool_call_output"):
                t["pending"].discard(p["call_id"])
        elif kind == "event_msg" and tag == "item_completed":
            t["last"] = stamp
            if p["item"].get("type") in TOOLS and p.get("started_at_ms") and p.get("completed_at_ms"):
                t["spans"].append((p["started_at_ms"] / 1000, p["completed_at_ms"] / 1000))
        elif kind == "event_msg" and tag in ("task_complete", "turn_aborted"):
            if tag == "task_complete" and t["mode"] and t["output"] and t["model"] and t["effort"]:
                elapsed = stamp - t["start"] - duration(t["spans"], t["start"], stamp)
                if elapsed > 0:
                    self.timings.append([int(stamp), t["model"], t["effort"], t["mode"],
                                         round(t["output"] / elapsed, 2), p.get("time_to_first_token_ms")])
            t.update(end=stamp, last=stamp, first=p.get("time_to_first_token_ms"), aborted=tag == "turn_aborted")

    def report(self, now, cutoff):
        days = [dict(day=d, model=m, counts=row[:5], turns=len(row[5]))
                for (d, m), row in self.days.items() if d >= cutoff]
        last = None
        t = self.last
        if t:
            end = t["end"] or now
            last = {k: t[k] for k in ("start", "end", "last", "first", "model", "effort", "mode", "output", "responses")}
            last.update(tools=round(duration(t["spans"], t["start"], end), 1), working=bool(t["pending"]),
                        aborted=t.get("aborted", False), samples=list(t["samples"]))
        return dict(days=days, latest=last, partial=self.errors > 0,
                    timings=[a for a in self.timings if a[0] >= now - 7 * 86400][-100:])


class Monitor:
    def __init__(self, root):
        self.root = root
        self.cache = {}
        self.executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="peak-metrics")
        self.future = None

    def scan(self, ids):
        cutoff = (datetime.now(ZONE).date() - timedelta(days=29)).isoformat()
        keep = {}
        for file in self.root.glob("*/*/*/rollout-*.jsonl"):
            tid = file.stem[-36:]
            if tid not in ids or file.is_symlink():
                continue
            log = self.cache.get(tid) or Rollout(tid)
            try:
                log.read(file)
                keep[tid] = log
            except OSError:
                continue
        self.cache = keep
        now = time.time()
        return dict(ok=True, at=int(now), load=round(os.getloadavg()[0], 1), cores=os.cpu_count(),
                    disk=shutil.disk_usage(self.root).free // 2**30,
                    reports={k: v.report(now, cutoff) for k, v in keep.items()})

    def collect(self, ids):
        # The initial scan must never block pairing or an approval request.
        from concurrent.futures import TimeoutError
        ids = set(ids)
        if self.future is None or self.future.done():
            if self.future and self.future.done() and self.future.exception() is None:
                result = self.future.result()
                if self.ids == ids and time.time() - result["at"] < 2:
                    return result
            self.ids = ids
            self.future = self.executor.submit(self.scan, ids)
        if self.ids == ids:
            try:
                return self.future.result(timeout=.25)
            except TimeoutError:
                pass
        return dict(ok=False, loading=True)
