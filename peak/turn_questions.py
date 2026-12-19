"""Match Codex's non-blocking questions to one live turn. No message text leaves the Mac."""

import json


def async_ids(tid, turn):
    if turn.get("status") != "inProgress" or not turn.get("id"):
        return []
    def compact(parts):
        return json.dumps(parts, separators=(",", ":"), ensure_ascii=False)

    # Only the most recent question batch can request attention. Keep every
    # question in that batch, and let the client intersect with Hub open IDs.
    for item in reversed(turn.get("items") or []):
        if (item.get("type") != "agentMessage" or item.get("delivery") != "async"
                or not item.get("id") or not item.get("questions")):
            continue
        ids = []
        for i, question in enumerate(item["questions"]):
            if isinstance(question, dict) and question.get("title"):
                native = compact(["request_user_input_async", item["id"], i])
                ids.append("codex-async-question:" + compact([tid, native]))
        if ids:
            return ids
    return []


def latest(tid, rpc, inspect_questions=False):
    def read(view):
        result = rpc("thread/turns/list", dict(threadId=tid, limit=1, itemsView=view,
                                               deferImages=True, sortDirection="desc"))
        return next(iter(result.get("data") or []), None)

    row = read("notLoaded")
    if not row:
        return None
    if inspect_questions and row.get("status") == "inProgress":
        # Read exactly one turn locally. A completion or turn change between
        # the two reads must win over the earlier metadata snapshot.
        row = read("full")
        if not row:
            return None
    state = {k: row.get(k) for k in ("id", "status", "startedAt", "completedAt")}
    if inspect_questions:
        state["questionIds"] = async_ids(tid, row)
    return state
