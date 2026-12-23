"""Write the two private login jobs. Provide the SSH destination and key locally."""
import argparse
import os
import plistlib
from pathlib import Path

root = Path('/Volumes/Mac数据盘/03-AI/Models/ASR/PeakVoice')
home = Path.home()
parser = argparse.ArgumentParser()
parser.add_argument('host')
parser.add_argument('key', type=Path)
args = parser.parse_args()
if args.host.startswith('-') or not args.key.is_file():
    parser.error('Invalid SSH destination or key')
os.umask(0o077)
sock = home / '.hapi/peak/qwen-asr.sock'
sock.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
jobs = {
    'qwen-asr': [str(root/'env/bin/python'), '-I', '-B', str(root/'mac_asr.py')],
    'qwen-link': ['/usr/bin/python3','-I','-B',str(sock.parent/'qwen_link.py'),
                  args.host, str(args.key.resolve())]
}
for name, argv in jobs.items():
    label = 'com.ypeak.' + name
    path = home / 'Library/LaunchAgents' / (label+'.plist')
    config = dict(Label=label, ProgramArguments=argv, KeepAlive=True, RunAtLoad=True,
                  ThrottleInterval=10, EnvironmentVariables=dict(
                      HF_HUB_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1',
                      TOKENIZERS_PARALLELISM='false', LANG='en_US.UTF-8'))
    if path.exists() and path.read_bytes() != plistlib.dumps(config):
        raise SystemExit(f'Review existing plist {label} before replacement')
    path.write_bytes(plistlib.dumps(config))
