"""Install the paired index worker with a private, relocatable CPython runtime."""
import argparse
import os
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys
import tempfile

NAME = "com.ypeak.peak-index"
RUNTIME = "python-3.12"
BINARY = Path("bin/python3.12")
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


def verify(root, libs):
    if (root.resolve() != root or (root / BINARY).resolve() != root / BINARY
            or libs.resolve() != libs or (libs / "websockets").is_symlink()):
        raise ValueError("Expected local runtime directories")
    if sys.platform == "darwin":
        objects = [root / BINARY, *root.glob("lib/*.dylib"),
                   *(root / "lib/python3.12/lib-dynload").glob("*.so"),
                   *(libs / "websockets").glob("*.so")]
        output = subprocess.check_output(["/usr/bin/otool", "-L", *objects], text=True, timeout=30)
        for line in output.splitlines():
            if line.startswith("\t/") and not line.startswith(("\t/usr/lib/", "\t/System/Library/")):
                raise ValueError("Python has non-relocatable library dependencies")
    subprocess.run([str(root / BINARY), "-I", "-S", "-B", "-c", PROBE, str(root), str(libs)],
                   check=True, timeout=20)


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


def install(job, content, activate):
    job.parent.mkdir(parents=True, exist_ok=True)
    domain = f"gui/{os.getuid()}"
    old = job.read_bytes() if job.exists() else None
    with tempfile.TemporaryDirectory(dir=job.parent) as temp:
        candidate = Path(temp) / job.name
        candidate.write_bytes(plistlib.dumps(content))
        subprocess.run(["/usr/bin/plutil", "-lint", str(candidate)], check=True)
        candidate.replace(job)
        if not activate:
            return
        subprocess.run(["launchctl", "bootout", domain + "/" + NAME], stderr=subprocess.DEVNULL)
        try:
            subprocess.run(["launchctl", "bootstrap", domain, str(job)], check=True)
        except subprocess.CalledProcessError:
            if old is None:
                job.unlink()
            else:
                candidate.write_bytes(old)
                candidate.replace(job)
                subprocess.run(["launchctl", "bootstrap", domain, str(job)], check=True)
            raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--stage", type=Path, help="Prepare a staged worker without loading it")
    mode.add_argument("--check", action="store_true", help="Verify installed runtime and agent without changes")
    parser.add_argument("--source", type=Path, default=Path(sys.base_prefix), help="Relocatable CPython 3.12 prefix")
    args = parser.parse_args()
    os.umask(0o077)
    home = Path.home()
    live = (home / ".hapi/peak").resolve()
    folder = args.stage.expanduser().resolve() if args.stage else live
    if args.stage and folder == live:
        parser.error("Use a separate staging directory")
    job = (folder if args.stage else home / "Library/LaunchAgents") / (NAME + ".plist")
    if not (folder / "worker.py").is_file() or (not args.stage and not (folder / "worker.key").is_file()):
        parser.error("Stage worker.py and pair the Mac first")
    config = spec(home, folder)
    if args.check:
        verify(folder / RUNTIME, folder / "libs")
        if plistlib.loads(job.read_bytes())["ProgramArguments"] != config["ProgramArguments"]:
            parser.error("LaunchAgent does not use the private runtime")
        print("Private runtime and index LaunchAgent OK")
        return
    prepare(folder, args.source)
    install(job, config, not args.stage)


if __name__ == "__main__":
    main()
