"""Hub calls use stdin for tokens, never process arguments."""

import json
import pathlib
import subprocess as sp

cfg = json.loads((pathlib.Path.home() / ".hapi/settings.json").read_text())


def api(path, method="GET", payload=None):
    args = [
        "curl",
        "--fail",
        "-sS",
        "--max-time",
        "32",
        "-X",
        method,
        cfg["apiUrl"] + "/api/" + path,
    ]
    if payload is not None:
        args += ["-H", "Content-Type: application/json", "--data-binary", "@-"]
        data = json.dumps(payload)
    else:
        args += ["-H", "@-"]
        data = "Authorization: Bearer " + bearer + "\n"
    return json.loads(sp.check_output(args, input=data.encode()) or b"{}")


bearer = api("auth", "POST", dict(accessToken=cfg["cliApiToken"]))["token"]
