"""Read-only DeepSeek account balance. Only the socket worker sees the API key."""
import json
import os
import re
import socket
import threading
import time
import urllib.request
from contextlib import closing


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def normalize(data):
    available = data["is_available"]
    items = data["balance_infos"]
    if type(available) is not bool or not isinstance(items, list) or not 1 <= len(items) <= 2:
        raise ValueError()
    balances = {}
    for row in items:
        currency = row["currency"]
        if currency not in ("CNY", "USD") or currency in balances:
            raise ValueError()
        amounts = [row[k] for k in ("total_balance", "topped_up_balance", "granted_balance")]
        if not all(isinstance(x, str) and re.fullmatch(r"-?[0-9]{1,14}(?:\.[0-9]{1,12})?", x)
                   for x in amounts):
            raise ValueError()
        balances[currency] = dict(total=amounts[0], paid=amounts[1], gift=amounts[2])
    return dict(available=available, balances=balances)


def query():
    key = os.environ["RADAR_LLM_KEY"].strip()
    if not key:
        raise ValueError()
    request = urllib.request.Request("https://api.deepseek.com/user/balance",
                                     headers={"Authorization": "Bearer " + key})
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    with client.open(request, timeout=6) as response:
        return normalize(json.loads(response.read(8192)))


def local_query():
    with closing(socket.socket(socket.AF_UNIX)) as conn:
        conn.settimeout(9)
        conn.connect("/run/peak-balance.sock")
        with conn.makefile("rb") as stream:
            result = json.loads(stream.readline(4096))
    if not result.get("balances"):
        raise ValueError()
    return result


class BalanceCache:
    def __init__(self, fetch=local_query):
        self.lock = threading.Lock()
        self.fetch = fetch
        self.last = None
        self.attempt = float("-inf")
        self.ok = False

    def get(self, refresh=False):
        with self.lock:
            age = time.monotonic() - self.attempt
            if age >= (10 if refresh else 180 if self.ok else 30):
                try:
                    value = self.fetch()
                    self.last = dict(value, fetched=int(time.time()))
                    self.ok = True
                except Exception:
                    # Never forward HTTP errors or provider response bodies.
                    self.ok = False
                self.attempt = time.monotonic()
            return dict(ok=self.ok, snapshot=self.last)


if __name__ == "__main__":
    try:
        print(json.dumps(query()))
    except Exception:
        print("{}")
