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
        return json.loads(result.stdout)
    except (ValueError, OSError, subprocess.SubprocessError):
        return dict(ok=False, error='Mac 记忆服务不可用，请检查 Peak Brain')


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
