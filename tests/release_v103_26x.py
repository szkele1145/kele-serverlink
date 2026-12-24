# -*- coding: utf-8 -*-
"""向现有 v1.0.3 Release 追加 26.x Fabric jar（不删除现有资产）。"""
import io, json, sys, time, urllib.parse, urllib.request
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
T = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
R = "szkele1145/kele-serverlink"
TAG = "v1.0.3"
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
ASSETS = [
    BASE + r"\fabric-26.1\build\libs\keleserverlink-fabric-26.1-1.0.3.jar",
    BASE + r"\fabric-26.2\build\libs\keleserverlink-fabric-26.2-1.0.3.jar",
    BASE + r"\fabric-26.3\build\libs\keleserverlink-fabric-26.3-1.0.3.jar",
    BASE + r"\fabric-26.4\build\libs\keleserverlink-fabric-26.4-1.0.3.jar",
]
# GitHub 资产名统一为发布命名风格
NAMES = [
    "keleserverlink-26.1-fabric-1.0.3.jar",
    "keleserverlink-26.2-fabric-1.0.3.jar",
    "keleserverlink-26.3-fabric-1.0.3.jar",
    "keleserverlink-26.4-fabric-1.0.3.jar",
]

def req(url, method="GET", data=None, ctype="application/json", retries=6):
    h = {"Authorization": "token " + T, "User-Agent": "kele", "Accept": "application/vnd.github+json"}
    body = None
    if data is not None:
        body = json.dumps(data, ensure_ascii=False).encode() if ctype == "application/json" else data
        h["Content-Type"] = ctype
    last = None
    for i in range(retries):
        try:
            r = urllib.request.Request(url, data=body, headers=h, method=method)
            with urllib.request.urlopen(r, timeout=300) as resp:
                raw = resp.read()
                return resp.status, (json.loads(raw) if raw else None)
        except Exception as e:
            last = e; time.sleep(2 + i * 2)
    raise last

_, rel = req(f"https://api.github.com/repos/{R}/releases/tags/{TAG}")
existing = {a["name"] for a in rel.get("assets", [])}
print("existing:", sorted(existing))
up = rel["upload_url"].split("{")[0]
for path, name in zip(ASSETS, NAMES):
    if name in existing:
        print("skip (already uploaded):", name)
        continue
    _, a = req(up + "?name=" + urllib.parse.quote(name), "POST", open(path, "rb").read(),
               "application/java-archive")
    print("upload", name, "->", (a or {}).get("size"))
_, rs = req(f"https://api.github.com/repos/{R}/releases?per_page=5")
for r in rs:
    if r.get("tag_name") == TAG:
        print("FINAL:", [(a["name"], a["size"]) for a in r["assets"]])
