"""Read only the public quota counters from the local Codex connection."""
import json
import math
import time


def counters(result, now):
    limits = (result.get("rateLimitsByLimitId") or {}).get("codex") or result.get("rateLimits") or {}
    windows = []
    for field in ("primary", "secondary"):
        source = limits.get(field) or {}
        used = source.get("usedPercent")
        minutes = source.get("windowDurationMins")
        reset = source.get("resetsAt")
        if type(used) not in (int, float) or not math.isfinite(used) or used < 0:
            continue
        if type(reset) is not int or reset <= 0:
            reset = None
        if reset is not None and reset <= now:
            continue
        windows.append(dict(remaining=max(0, 100 - used),
                            minutes=minutes if type(minutes) is int and minutes > 0 else None,
                            reset=reset))
    return dict(ok=bool(windows), fetched=now, windows=windows)


def read_quota(connect, socket):
    with connect(str(socket), open_timeout=3, close_timeout=1) as ws:
        def call(i, method, params):
            ws.send(json.dumps(dict(id=i, method=method, params=params)))
            deadline = time.monotonic() + 6
            while True:
                data = json.loads(ws.recv(timeout=max(0, deadline - time.monotonic())))
                if data.get("id") == i and "method" not in data:
                    return data["result"]

        call(1, "initialize", dict(clientInfo=dict(name="peak_meter", version="1")))
        ws.send(json.dumps(dict(method="initialized")))
        return counters(call(2, "account/rateLimits/read", {}), int(time.time()))
