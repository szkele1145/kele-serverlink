# -*- coding: utf-8 -*-
"""发布 v1.0.3：三平台 jar + 插件到 GitHub Release。"""
import io, json, sys, time, urllib.parse, urllib.request
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
T = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
R = "szkele1145/kele-serverlink"
TAG = "v1.0.3"
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
ASSETS = [
    BASE + r"\keleserverlink-1.21.1-neoforge-1.0.3.jar",
    BASE + r"\forge-1.20.1\build\libs\keleserverlink-forge-1.20.1-1.0.3.jar",
    BASE + r"\fabric-1.20.1\build\libs\keleserverlink-fabric-1.0.3.jar",
    BASE + r"\tools\mcdr-updater\kele_mod_updater.mcdr",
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
for a in list(rel.get("assets", [])):
    req(f"https://api.github.com/repos/{R}/releases/assets/{a['id']}", "DELETE")
    print("deleted", a["name"])
_, rel = req(f"https://api.github.com/repos/{R}/releases/tags/{TAG}")
up = rel["upload_url"].split("{")[0]
for path in ASSETS:
    name = path.split("\\")[-1]
    _, a = req(up + "?name=" + urllib.parse.quote(name), "POST", open(path, "rb").read(),
               "application/java-archive" if name.endswith(".jar") else "application/octet-stream")
    print("upload", name, "->", (a or {}).get("size"))
_, rs = req(f"https://api.github.com/repos/{R}/releases?per_page=5")
for r in rs:
    if r.get("tag_name") == TAG:
        print("FINAL:", [(a["name"], a["size"]) for a in r["assets"]])
