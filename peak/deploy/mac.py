"""Stage Mac runtime files. Only --activate changes LaunchAgents."""
import argparse
import hashlib
import json
import os
import plistlib
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import install_agent as index

FILES = ("api.py", "delivery.py", "monitor.py", "preview.py", "memory_policy.py", "mac_workspace.py", "project_sidebar.py", "quota.py",
         "reconnect.py", "select_session.py", "start.sh", "thread_actions.py", "turn_questions.py", "worker.py")


def agent(name, args, **options):
    label = "com.ypeak.peak-" + name
    return dict(Label=label, ProgramArguments=args, **options)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("bridge", type=Path, help="bridge.sh output directory")
    parser.add_argument("--source", type=Path, default=Path(sys.base_prefix),
                        help="Relocatable CPython 3.12 prefix for the Mac index")
    parser.add_argument("--tunnel", help="optional SSH config alias for local web UI")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--activate", action="store_true")
    mode.add_argument("--stage", type=Path)
    args = parser.parse_args()
    live = (Path.home() / ".hapi/peak").resolve()
    dest = live if args.activate else args.stage.expanduser().resolve()
    if not args.activate and (dest == live or (dest.exists() and any(dest.iterdir()))):
        parser.error("Choose an empty staging directory")
    if args.tunnel and (args.tunnel.startswith("-") or any(c.isspace() for c in args.tunnel)):
        parser.error("Use an SSH host alias")
    if args.activate:
        if len((dest / "worker.key").read_text().strip()) != 64:
            parser.error("Invalid worker.key")
        cfg = json.loads((dest.parent / "settings.json").read_text())
        if not cfg.get("cliApiToken") or not cfg.get("apiUrl", "").startswith("https://"):
            parser.error("Pair this Mac with the HTTPS Hub first")
    os.umask(0o077)
    binary = Path("bun-darwin-arm64/hapi")
    if not (args.bridge / binary).is_file():
        parser.error("Build bridge.sh first")
    manifest = args.bridge / "bridge-manifest.txt"
    digest = hashlib.sha256((args.bridge / binary).read_bytes()).hexdigest()
    expected = digest + "  " + str(binary)
    if not manifest.is_file() or expected not in manifest.read_text().splitlines():
        parser.error("Bridge manifest missing or executable changed. Rebuild with bridge.sh")
    # Verify an existing shared installation before touching any live files.
    job = Path.home() / "Library/LaunchAgents" / (index.NAME + ".plist")
    previous = index.read_job(job)
    studio = index.configured_studio(Path.home(), live, previous)
    if studio is not None and args.activate:
        index.verify(studio, live / "libs", index.STUDIO_BINARY)
    else:
        dest.mkdir(parents=True, exist_ok=True)
        subprocess.run([sys.executable, "-m", "pip", "install", "--target", str(dest / "libs"),
                        "--upgrade", "websockets==17.4"], check=True)
    if index.read_job(job) != previous:
        raise RuntimeError("Index LaunchAgent changed during upgrade")
    for source in FILES:
        shutil.copy2(ROOT / source, dest / source)
    target = dest / "cli" / binary
    target.parent.mkdir(parents=True, exist_ok=True)
    if (target.is_symlink() or not target.is_file() or not os.access(target, os.X_OK)
            or hashlib.sha256(target.read_bytes()).hexdigest() != digest):
        with tempfile.TemporaryDirectory(dir=target.parent) as temp:
            candidate = Path(temp) / "hapi"
            shutil.copy2(args.bridge / binary, candidate)
            if hashlib.sha256(candidate.read_bytes()).hexdigest() != digest:
                raise RuntimeError("Bridge changed during upgrade")
            candidate.replace(target)
    shutil.copy2(manifest, dest / "cli" / manifest.name)
    # Recheck the selected runtime immediately before loading any agents.
    index.configure(Path.home(), args.stage, args.source, previous)
    agents = [agent("desktop", ["/bin/sh", str(dest / "start.sh")], RunAtLoad=True)]
    if args.tunnel:
        agents.append(agent("web", ["/usr/bin/ssh", "-NT", "-M", "-S", str(dest / "tunnel.sock"),
                                    "-o", "ServerAliveInterval=35", "-o", "ServerAliveCountMax=3",
                                    "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
                                    "-o", "ExitOnForwardFailure=yes", "-o", "IdentitiesOnly=yes",
                                    "-L", "127.0.0.1:43061:127.0.0.1:3006", args.tunnel],
                            KeepAlive=True, ThrottleInterval=12, Umask=0o077))
    folder = Path.home() / "Library/LaunchAgents" if args.activate else dest
    folder.mkdir(parents=True, exist_ok=True)
    service = f"gui/{os.getuid()}"
    for spec in agents:
        path = folder / (spec["Label"] + ".plist")
        path.write_bytes(plistlib.dumps(spec))
        if args.activate:
            subprocess.run(["launchctl", "bootout", service + "/" + spec["Label"]], check=False)
            subprocess.run(["launchctl", "bootstrap", service, str(path)], check=True)


if __name__ == "__main__":
    main()
