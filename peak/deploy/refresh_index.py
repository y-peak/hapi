"""Update only the private index on an existing host. No Hub, desktop or Codex restart."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]


def refresh(root, files, restart):
    """Stage all bytes before switching any file. Preserve the live binary inode."""
    if not root.is_dir() or root.resolve() != root:
        raise ValueError("Expected a local installation")
    with tempfile.TemporaryDirectory(dir=root, prefix=".index-stage-") as directory:
        stage = Path(directory)
        for name, (source, mode) in files.items():
            live = root / name
            if not live.resolve().is_relative_to(root) or live.resolve() != live or live.is_symlink():
                raise ValueError("Refusing a linked destination")
            if live.suffix == ".py":
                compile(source.read_bytes(), name, "exec")
            target = stage / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
            target.chmod(mode)
            if digest(source) != digest(target):
                raise RuntimeError("Staged file changed")
        save = Path(tempfile.mkdtemp(dir=root, prefix=".index-before-"))
        for name in files:
            if (root / name).is_file():
                (save / name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(root / name, save / name)
        print("Index backup", save, flush=True)
        changed = []
        try:
            for name in files:
                (stage / name).replace(root / name)
                changed.append(name)
            restart()
        except BaseException:
            for name in reversed(changed):
                if (save / name).is_file():
                    shutil.copy2(save / name, stage / name)
                    (stage / name).replace(root / name)
                else:
                    (root / name).unlink(missing_ok=True)
            if changed:
                restart()
            raise
        return save


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").digest()


def run(*args):
    return subprocess.check_output(args, text=True, timeout=30)


def hub():
    if os.geteuid() or sys.platform != "linux":
        raise SystemExit("Run on the Linux Hub")
    root = Path("/opt/peak-hapi")
    run("systemctl", "is-active", "--quiet", "peak-index")
    if run("ss", "-Hnt", "state", "established", "( sport = :3016 or sport = :18752 )").strip():
        raise SystemExit("Index or speech traffic in flight. Retry between requests.")

    def restart():
        run("systemctl", "restart", "peak-index")
        for _ in range(30):
            try:
                if run("curl", "--max-time", "1", "-s", "-o", "/dev/null", "-w", "%{http_code}",
                       "http://127.0.0.1:3016/api/peak/status") == "401":
                    run("systemctl", "is-active", "--quiet", "peak-index")
                    return
            except subprocess.CalledProcessError:
                pass
            time.sleep(.25)
        raise RuntimeError("Index startup probe failed")

    refresh(root, {name: (ROOT / name, 0o644) for name in
                   ("preview.py", "voice_stream.py", "server.py")}, restart)


def mac(bridge):
    if sys.platform != "darwin" or os.geteuid() == 0:
        raise SystemExit("Run as the user of the installed Mac index")
    root = Path.home() / ".hapi/peak"
    label = "gui/" + str(os.getuid()) + "/com.ypeak.peak-index"
    run(sys.executable, "-B", ROOT / "install_agent.py", "--check")
    run("launchctl", "print", label)
    binary = "bun-darwin-arm64/hapi"
    manifest = bridge / "bridge-manifest.txt"
    if digest(bridge / binary).hex() + "  " + binary not in manifest.read_text().splitlines():
        raise ValueError("Rebuild with bridge.sh")
    run("/usr/bin/codesign", "--verify", "--strict", bridge / binary)

    def restart():
        run("launchctl", "kickstart", "-k", label)
        for _ in range(30):
            if "state = running" in run("launchctl", "print", label):
                return
            time.sleep(.25)
        raise RuntimeError("Index agent startup probe failed")

    files = {name: (ROOT / name, 0o600) for name in
             ("delivery.py", "preview.py", "reconnect.py", "select_session.py", "worker.py")}
    files["reload_idle_bridge.py"] = (ROOT / "deploy/reload_idle_bridge.py", 0o700)
    files["cli/" + binary] = (bridge / binary, 0o755)
    files["cli/bridge-manifest.txt"] = (manifest, 0o600)
    refresh(root, files, restart)


if __name__ == "__main__":
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--hub", action="store_true")
    mode.add_argument("--mac", type=Path, metavar="BRIDGE_DIR")
    args = parser.parse_args()
    if args.hub:
        hub()
    else:
        mac(args.mac)
