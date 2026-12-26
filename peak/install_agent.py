"""Install the paired index worker, keeping an existing verified studio runtime."""
import argparse
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
import sys
import tempfile

NAME = "com.ypeak.peak-index"
RUNTIME = "python-3.12"
BINARY = Path("bin/python3.12")
STUDIO_BINARY = Path("bin/PeakStudioPython")
FLAGS = ["-E", "-S", "-B"]

# Check the relocated interpreter itself, not the interpreter running this installer.
PROBE = """
import sys
from pathlib import Path
root, libs = map(lambda value: Path(value).resolve(), sys.argv[1:])
if (sys.version_info[:2] != (3, 12) or Path(sys.base_prefix).resolve() != root
        or Path(sys.executable).resolve().parent != root/'bin'
        or any(not Path(p).resolve().is_relative_to(root) for p in sys.path)):
    raise SystemExit('Python runtime is not self-contained')
sys.path.insert(0, str(libs))
import ssl, sqlite3, fcntl, subprocess, hashlib, concurrent.futures
import websockets
from websockets.sync.client import unix_connect
if websockets.__version__ != '17.4' or not Path(websockets.__file__).resolve().is_relative_to(libs):
    raise SystemExit('Expected private websockets 17.4')
"""


def verify(root, libs, binary=BINARY):
    exe = root / binary
    if (binary not in (BINARY, STUDIO_BINARY) or root.resolve() != root or exe.resolve() != exe
            or libs.resolve() != libs or (libs / "websockets").is_symlink()):
        raise ValueError("Expected local runtime directories")
    if sys.platform == "darwin":
        if binary == STUDIO_BINARY:
            subprocess.run(["/usr/bin/codesign", "--verify", "--strict", str(exe)], check=True, timeout=15)
        objects = [exe, *root.glob("lib/*.dylib"),
                   *(root / "lib/python3.12/lib-dynload").glob("*.so"),
                   *(libs / "websockets").glob("*.so")]
        output = subprocess.check_output(["/usr/bin/otool", "-L", *objects], text=True, timeout=30)
        for line in output.splitlines():
            if line.startswith("\t/") and not line.startswith(("\t/usr/lib/", "\t/System/Library/")):
                raise ValueError("Python has non-relocatable library dependencies")
    subprocess.run([str(exe), "-I", "-S", "-B", "-c", PROBE, str(root), str(libs)],
                   check=True, timeout=20)


def read_job(job):
    if job.is_symlink():
        raise ValueError("Refusing a linked index LaunchAgent")
    try:
        info = job.stat()
    except FileNotFoundError:
        return None
    if not job.is_file() or info.st_uid != os.getuid() or info.st_mode & 0o022:
        raise ValueError("Check ownership and permissions of the index LaunchAgent")
    return job.read_bytes()


def configured_studio(home, live, previous):
    """Reuse only the interpreter already selected for this user's index."""
    if previous is None:
        return None
    current = plistlib.loads(previous)
    args = current.get("ProgramArguments") if isinstance(current, dict) else None
    if (not isinstance(args, list) or not args or not isinstance(args[0], str)
            or current.get("Label") != NAME or "Program" in current):
        raise ValueError("Unrecognized index LaunchAgent, check it before upgrading")
    if args[0] == str(live / RUNTIME / BINARY):
        return None
    exe = Path(args[0])
    root = exe.parent.parent
    if (root.parent != home / "Library/Application Support/PeakRuntime"
            or not re.fullmatch(r"3\.12\.[0-9]+", root.name) or exe != root / STUDIO_BINARY
            or args != [str(exe), *FLAGS, str(live / "worker.py")]):
        raise ValueError("Unexpected Python entry or flags, leaving the existing index unchanged")
    if (not exe.is_file() or not os.access(exe, os.X_OK) or exe.resolve() != exe
            or any(p.stat().st_uid != os.getuid() or p.stat().st_mode & 0o022
                   for p in (root.parent, root, exe.parent, exe))):
        raise ValueError("Check the existing PeakStudioPython, no private fallback will be installed")
    return root


def prepare(folder, source):
    """Never replace a live executable. Reuse only after checking its imports."""
    root = folder / RUNTIME
    libs = folder / "libs"
    if not root.exists():
        source = source.resolve()
        with tempfile.TemporaryDirectory(dir=folder, prefix=".install-") as staging:
            build = Path(staging)
            (build / "bin").mkdir()
            shutil.copy2(source / BINARY, build / BINARY)

            stdlib = Path("lib/python3.12")
            shutil.copytree(source / stdlib, build / stdlib,
                            ignore=shutil.ignore_patterns("site-packages", "__pycache__", "*.pyc", "_tkinter*.so"))
            for dylib in (source / "lib").glob("libpython3.12*.dylib"):
                shutil.copy2(dylib, build / "lib" / dylib.name)
            verify(build, libs)
            build.rename(root)
    verify(root, libs)
    return root / BINARY


def spec(home, folder):
    return dict(
        Label=NAME, RunAtLoad=True, KeepAlive=True, ThrottleInterval=12,
        ProgramArguments=[str(folder / RUNTIME / BINARY), *FLAGS, str(folder / "worker.py")],
        WorkingDirectory=str(folder), Umask=0o077,
        EnvironmentVariables=dict(PATH=str(home / ".local/bin")
            + ":/Applications/ChatGPT.app/Contents/Resources/codex-cli/bin:/usr/bin:/bin:/usr/sbin:/sbin"),
        StandardOutPath=str(folder / "index.log"), StandardErrorPath=str(folder / "index.log"),
    )


def install(job, content, activate, *, previous=None):
    job.parent.mkdir(parents=True, exist_ok=True)
    domain = f"gui/{os.getuid()}"
    with tempfile.TemporaryDirectory(dir=job.parent) as temp:
        candidate = Path(temp) / job.name
        candidate.write_bytes(plistlib.dumps(content))
        subprocess.run(["/usr/bin/plutil", "-lint", str(candidate)], check=True)
        if activate and read_job(job) != previous:
            raise RuntimeError("Index LaunchAgent changed during upgrade")
        candidate.replace(job)
        if not activate:
            return
        subprocess.run(["launchctl", "bootout", domain + "/" + NAME], stderr=subprocess.DEVNULL)
        try:
            subprocess.run(["launchctl", "bootstrap", domain, str(job)], check=True)
        except subprocess.CalledProcessError:
            if previous is None:
                job.unlink()
            else:
                candidate.write_bytes(previous)
                candidate.replace(job)
                subprocess.run(["launchctl", "bootstrap", domain, str(job)], check=True)
            raise


def configure(home, stage, source, previous, *, check=False):
    live = (home / ".hapi/peak").resolve()
    folder = stage.expanduser().resolve() if stage else live
    live_job = home / "Library/LaunchAgents" / (NAME + ".plist")
    if stage and folder in (live, live_job.parent.resolve()):
        raise ValueError("Use a separate staging directory")
    if read_job(live_job) != previous:
        raise RuntimeError("Index LaunchAgent changed during upgrade")
    job = folder / live_job.name if stage else live_job
    if check and previous is None:
        raise ValueError("No installed index LaunchAgent to check")
    if not (folder / "worker.py").is_file() or (not stage and not (folder / "worker.key").is_file()):
        raise ValueError("Stage worker.py and pair the Mac first")
    config = spec(home, folder)
    studio = configured_studio(home, live, previous)
    if studio is not None:
        verify(studio, folder / "libs", STUDIO_BINARY)
        config["ProgramArguments"][0] = str(studio / STUDIO_BINARY)
    elif check:
        if plistlib.loads(previous)["ProgramArguments"] != config["ProgramArguments"]:
            raise ValueError("Index arguments do not match the private runtime")
        verify(folder / RUNTIME, folder / "libs")
    else:
        prepare(folder, source)
    if check:
        if read_job(job) != previous:
            raise ValueError("LaunchAgent does not match the verified runtime")
        print(("PeakStudioPython" if studio else "Private runtime") + " and index LaunchAgent OK")
        return
    install(job, config, not stage, previous=previous)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--stage", type=Path, help="Prepare a staged worker without loading it")
    mode.add_argument("--check", action="store_true", help="Verify installed runtime and agent without changes")
    parser.add_argument("--source", type=Path, default=Path(sys.base_prefix), help="Relocatable CPython 3.12 prefix")
    args = parser.parse_args()
    os.umask(0o077)
    home = Path.home()
    previous = read_job(home / "Library/LaunchAgents" / (NAME + ".plist"))
    configure(home, args.stage, args.source, previous, check=args.check)


if __name__ == "__main__":
    main()
