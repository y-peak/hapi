"""Bind the same-host Hub after testing the local speech service. No external HTTP."""
import argparse
import http.client
import io
import json
import secrets
import time
import wave
from pathlib import Path

BASE = "http://127.0.0.1:18752/v1"
SENSE = "sensevoice-small"
QWEN = "qwen3-asr-1.7b"


def request(port, path, token="", body=None, content_type="application/json", method=None):
    headers = {"Content-Type": content_type}
    if token:
        headers["Authorization"] = "Bearer " + token
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=90)
    try:
        conn.request(method or ("GET" if body is None else "POST"), path, body, headers)
        response = conn.getresponse()
        if response.status != 200:
            raise RuntimeError(f"{path} returned HTTP {response.status}")
        return json.loads(response.read())
    finally:
        conn.close()


def sample():
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", ""))
        wav.writeframes(bytes(32000))
    return buf.getvalue()


def transcribe(port, token, audio, kind, model=SENSE):
    boundary = secrets.token_hex(16)
    data = bytearray()
    for key, value in dict(provider="openai-compatible", mode="standard", model=model).items():
        data.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    data.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="test.{kind}"\r\n'.encode())
    data.extend(f'Content-Type: audio/{"mp4" if kind == "m4a" else "wav"}\r\n\r\n'.encode())
    data.extend(audio)
    data.extend(f'\r\n--{boundary}--\r\n'.encode())
    path = "/api/voice/transcription" if port == 3006 else "/v1/audio/transcriptions"
    result = request(port, path, token, bytes(data), "multipart/form-data; boundary=" + boundary)
    if not isinstance(result.get("text"), str):
        raise ValueError("Missing transcript")
    if port == 18752 and result.get("model", SENSE) != model:
        raise ValueError("Unexpected local speech engine")
    return result["text"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["bind", "check"])
    parser.add_argument("--engine", choices=[SENSE, QWEN], default=SENSE)
    parser.add_argument("--sample", type=Path, help="Synthetic speech in M4A format")
    args = parser.parse_args()
    key = Path("/opt/peak-voice/token").read_text().strip()
    for attempt in range(30):
        try:
            transcribe(18752, key, sample(), "wav", args.engine)
            break
        except ConnectionRefusedError:
            if attempt == 29:
                raise
            time.sleep(1)
    cfg = json.loads(Path("/var/lib/peak-hapi/settings.json").read_text())
    auth = json.dumps({"accessToken": cfg["cliApiToken"]}).encode()
    bearer = request(3006, "/api/auth", body=auth)["token"]
    path = "/api/voice/transcription/credentials"
    current = request(3006, path, bearer)["openaiCompatible"]
    if current.get("baseUrl") == BASE and current.get("model") == args.engine:
        print(f"Local {args.engine} already selected")
    elif args.action == "bind" and (
            (current.get("baseUrl") == BASE and current.get("model") in (SENSE, QWEN))
            or not (current["configured"] or current["apiKey"]["configured"]
                    or current.get("baseUrl") or current.get("model"))):
        payload = dict(openaiCompatible=dict(baseUrl=BASE, model=args.engine, apiKey=key))
        request(3006, path, bearer, json.dumps(payload).encode(), method="PUT")
    else:
        raise SystemExit("Hub binding absent or different. No provider has been overwritten.")
    audio = args.sample.read_bytes() if args.sample else sample()
    text = transcribe(3006, bearer, audio, "m4a" if args.sample else "wav", args.engine)
    if args.sample and not text.strip():
        raise SystemExit("Expected speech in sample")
    print(f"Hub → {args.engine} OK ({len(text)} characters)")


if __name__ == "__main__":
    main()
