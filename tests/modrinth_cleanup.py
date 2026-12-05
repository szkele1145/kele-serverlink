# -*- coding: utf-8 -*-
"""清理 Modrinth 多余的 1.0.1 版本（保留指定 id）。"""
import io
import json
import sys
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.mrtoken", encoding="utf-8").read().strip()
API = "https://api.modrinth.com/v2"
PID = "fhBFPXUb"
KEEP = "jNkb0IOc"


def req(url, method="GET"):
    r = urllib.request.Request(url, headers={"Authorization": TOKEN, "User-Agent": "kele"},
                               method=method)
    with urllib.request.urlopen(r, timeout=60) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


st, versions = req(f"{API}/project/{PID}/version")
print("versions:", len(versions), "| status:", st)
for v in versions:
    print("  ", v["id"], v["version_number"], v.get("status"))

for v in versions:
    if v["version_number"] == "1.0.1" and v["id"] != KEEP:
        try:
            s, _ = req(f"{API}/version/{v['id']}", "DELETE")
            print("deleted", v["id"], "->", s)
        except Exception as e:
            print("delete failed", v["id"], e)

st, versions = req(f"{API}/project/{PID}/version")
print("\nremaining:")
for v in versions:
    print("  ", v["id"], v["version_number"], v.get("status"),
          "| files:", [f["filename"] for f in v.get("files", [])])
