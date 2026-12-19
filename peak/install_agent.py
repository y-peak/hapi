"""Install the signed-in user's title and restore worker after pairing."""

from pathlib import Path
import os
import plistlib
import subprocess
import sys

home = Path.home()
folder = home / ".hapi/peak"
name = "com.ypeak.peak-index"
job = home / "Library/LaunchAgents" / (name + ".plist")
service = "gui/" + str(os.getuid())
assert (folder / "worker.key").is_file() and (folder / "worker.py").is_file()
with job.open("wb") as f:
    plistlib.dump(
        dict(
            Label=name,
            RunAtLoad=True,
            KeepAlive=True,
            ThrottleInterval=12,
            ProgramArguments=[sys.executable, str(folder / "worker.py")],
            WorkingDirectory=str(folder),
            Umask=0o077,
            EnvironmentVariables=dict(
                PATH=str(home / ".local/bin")
                + ":/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin:/usr/bin:/bin:/usr/sbin:/sbin"
            ),
            StandardOutPath=str(folder / "index.log"),
            StandardErrorPath=str(folder / "index.log"),
        ),
        f,
    )
subprocess.run(
    ["launchctl", "bootout", service + "/" + name], stderr=subprocess.DEVNULL
)
subprocess.run(["launchctl", "bootstrap", service, str(job)], check=True)
