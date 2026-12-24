"""Prepare from the previous authenticated download on Mac, publish atomically on the Hub."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def inspect(path):
    certs = subprocess.check_output(["apksigner", "verify", "--print-certs", path], text=True)
    ids = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})$", certs, re.M)
    info = subprocess.check_output(["aapt", "dump", "badging", path], text=True)
    match = re.search(r"^package: name='io.github.ypeak.remote' versionCode='(\d+)' versionName='([^']+)'", info, re.M)
    if len(ids) != 1 or not match or 'application-debuggable' in info:
        raise SystemExit("Unexpected APK identity or debug build")
    return ids[0], int(match[1]), match[2]


def prepare(args):
    cert, old, _ = inspect(args.previous)
    signer, code, name = inspect(args.apk)
    if signer != cert or code <= old or args.apk.name != f"{code}.apk":
        raise SystemExit("Signing certificate, version order or filename mismatch")
    data = dict(code=code, name=name, sha256=digest(args.apk), notes=args.notes)
    with (args.apk.parent / "candidate.json").open("x") as out:
        json.dump(dict(previous=digest(args.previous), manifest=data), out, ensure_ascii=False)
    print(name, code, data["sha256"])


def publish(folder, releases):
    spec = json.loads((folder / "candidate.json").read_text())
    new = spec["manifest"]
    current = releases / "latest.json"
    previous = json.loads(current.read_text())
    code = int(new["code"])
    source = folder / f"{code}.apk"
    target = releases / source.name
    if (code <= int(previous["code"]) or previous["sha256"] != spec["previous"]
            or digest(source) != new["sha256"] or set(new) != set(previous)):
        raise SystemExit("Release changed or invalid candidate")
    with source.open("rb") as src, target.open("xb") as dst:
        shutil.copyfileobj(src, dst)
    target.chmod(0o644)
    if digest(target) != new["sha256"]:
        raise SystemExit("Installed APK mismatch")
    with (releases / f"latest.before-{code}.json").open("xb") as out:
        out.write(current.read_bytes())
    temp = releases / f".manifest-{code}"
    with temp.open("x") as out:
        json.dump(new, out, ensure_ascii=False)
    temp.chmod(0o644)
    temp.replace(current)
    print("Published", code, new["sha256"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    local = sub.add_parser("prepare")
    local.add_argument("previous", type=Path)
    local.add_argument("apk", type=Path)
    local.add_argument("notes")
    server = sub.add_parser("publish")
    server.add_argument("folder", type=Path)
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args)
    else:
        import fcntl
        with Path("/opt/peak-hapi/releases/.publish.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            publish(args.folder, Path(lock.name).parent)
