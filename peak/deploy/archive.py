"""Install a user launch agent for the selected external archive folder."""
import os
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys

root = Path(sys.argv[1]).resolve()
if not root.is_dir():
    raise SystemExit("Create the destination on the mounted drive first")
folder = Path.home()/'.hapi/peak'
assert (folder/'worker.key').is_file()
script = folder/'voice_archive.py'
shutil.copy2(Path(__file__).resolve().parents[1]/script.name, script)
label = 'com.ypeak.peak-voice-archive'
path = Path.home()/'Library/LaunchAgents'/(label + '.plist')
path.write_bytes(plistlib.dumps(dict(Label=label, ProgramArguments=[sys.executable, str(script)],
    EnvironmentVariables={'PEAK_VOICE_ARCHIVE': str(root)}, RunAtLoad=True, StartInterval=30, Umask=0o077)))
domain = 'gui/' + str(os.getuid())
subprocess.run(['launchctl','bootout',domain+'/'+label],stderr=subprocess.DEVNULL)
subprocess.run(['launchctl','bootstrap',domain,str(path)],check=True)
