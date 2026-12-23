"""Mac-only adapter to Peak Brain's local policy store."""
import json
import os
from pathlib import Path
import subprocess

DEFAULT_TOOL = Path('/Volumes/Mac数据盘/01-Workspace/MCP/peak-brain/session_policy.py')


def policy(data):
    tool = Path(os.environ.get('PEAK_MEMORY_POLICY', DEFAULT_TOOL))
    try:
        result = subprocess.run(['/usr/bin/python3', '-I', '-B', str(tool), 'request'],
                                input=json.dumps(data), text=True, capture_output=True,
                                check=True, timeout=5)
        reply = json.loads(result.stdout)
        if isinstance(reply, dict) and isinstance(reply.get("ok"), bool):
            if reply["ok"] and data["op"] == "memory-get" and not isinstance(reply.get("revision"), str):
                raise ValueError("missing policy revision")
            return reply
    except subprocess.TimeoutExpired:
        hint = "请在 Mac 允许 python3.12 访问可移动宗卷后重试" if tool.is_relative_to("/Volumes") else "请检查 Mac 上的 Peak Brain 后重试"
        return dict(ok=False, error="读取记忆设置超时，" + hint)
    except subprocess.CalledProcessError as failure:
        if any(code in (failure.stderr or "") for code in ("[Errno 1]", "[Errno 13]", "unable to open database file")):
            return dict(ok=False, error="无法访问记忆设置，请检查 Mac 上的磁盘访问权限后重试")
    except (ValueError, OSError, subprocess.SubprocessError):
        pass
    return dict(ok=False, error="Mac 记忆服务不可用，请检查 Peak Brain")


def prepare(payload):
    """Resolve a chat's native ID before exposing it or sending its first message."""
    op = payload['op']
    if op in ('memory-get', 'memory-set'):
        return policy(payload)
    if op not in ('start', 'fork'):
        return None
    baseline = policy(dict(op='memory-get', tid=''))
    if not baseline.get('ok'):
        return baseline
    payload = payload.copy()
    payload['revision'] = baseline['revision'].split('-')[0] + '-0'
    return payload


def initialize(payload, tid):
    if 'revision' not in payload:
        return None
    branch = payload['op'] == 'fork'
    result = policy(dict(op='inherit' if branch else 'initialize', tid=tid,
                         source=payload['tid'] if branch else '', revision=payload['revision'],
                         mode=payload.get('memory', 'default')))
    if not result.get('ok'):
        return dict(ok=False, error='Mac 已创建会话，但记忆设置未确认。请在列表长按检查，首条消息未发送。')
    return None
