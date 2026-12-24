"""Project Codex counters and an optional, display-only subscription date."""
import base64
from datetime import datetime
from pathlib import Path
import json
import math
import time


# Display names from openai/codex, codex-rs/protocol/src/auth.rs (KnownPlan).
PLAN_LABELS = {
    "free": "Free", "go": "Go", "plus": "Plus", "prolite": "Pro",
    "pro": "Pro (More)", "promax": "Pro (Max)", "team": "Team",
    "business": "Business", "enterprise": "Enterprise", "edu": "Edu",
    "education": "Edu", "edu_plus": "Edu Plus", "edu_pro": "Edu Pro",
}


def plan_type(result):
    primary = (result.get("rateLimits") or {}).get("planType")
    codex = (result.get("rateLimitsByLimitId") or {}).get("codex") or {}
    plan = primary or codex.get("planType")
    return plan.lower() if isinstance(plan, str) else None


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
    data = dict(ok=bool(windows), fetched=now, windows=windows)
    label = PLAN_LABELS.get(plan_type(result))
    if label:
        data["subscriptionPlan"] = label
    return data


def subscription_until(result, now, path):
    """Use local profile metadata only for display, never for authentication."""
    account = result.get("accountId")
    plan = plan_type(result)
    if not account or not plan or plan in ("free", "unknown"):
        return None
    try:
        profile = json.loads(path.read_text())
        tokens = profile["tokens"]
        if profile.get("auth_mode") != "chatgpt" or tokens.get("account_id") != account:
            return None
        _, payload, _ = tokens["id_token"].split(".")
        claims = json.loads(base64.urlsafe_b64decode(payload + "==="))["https://api.openai.com/auth"]
        if claims.get("chatgpt_account_id") != account or claims.get("chatgpt_plan_type") != plan:
            return None
        end = datetime.fromisoformat(claims["chatgpt_subscription_active_until"])
        if end.tzinfo is not None and now < end.timestamp() <= now + 366 * 86400:
            return int(end.timestamp())
    except (OSError, AttributeError, ValueError, TypeError, KeyError, OverflowError):
        pass
    return None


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
        result = call(2, "account/rateLimits/read", {})
        now = int(time.time())
        data = counters(result, now)
        until = subscription_until(result, now, Path.home() / ".codex/auth.json")
        if until:
            data["subscriptionUntil"] = until
        return data
