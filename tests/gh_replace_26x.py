# -*- coding: utf-8 -*-
"""GitHub Release v1.0.3 资产替换：删旧 26.x jar，传新 26.x jar。"""
import sys, io, json, urllib.request
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
REPO = "szkele1145/kele-serverlink"
TAG = "v1.0.3"
BASE = r"F:\vibe coding工程\gugubot-qq-ws"

def req(url, method="GET", data=None, headers=None, raw=False):
    h = {"Authorization": f"Bearer {TOKEN}", "Accept": "application/vnd.github+json",
         "User-Agent": "release-script"}
    if headers: h.update(headers)
    r = urllib.request.Request(url, data=data, method=method, headers=h)
    try:
        resp = urllib.request.urlopen(r, timeout=120)
        body = resp.read()
        return resp.status, body if raw else (json.loads(body) if body else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:300]

# 1) 找 Release
st, rel = req(f"https://api.github.com/repos/{REPO}/releases/tags/{TAG}")
assert st == 200, f"release lookup {st}: {rel}"
rid = rel["id"]
print(f"release id={rid} assets={len(rel['assets'])}")

# 2) 删除旧 26.x 资产（命名 keleserverlink-26.x-fabric-1.0.3.jar）
for a in rel["assets"]:
    if a["name"].startswith("keleserverlink-26.") and a["name"].endswith("-fabric-1.0.3.jar"):
        st2, _ = req(f"https://api.github.com/repos/{REPO}/releases/assets/{a['id']}", method="DELETE")
        print(f"deleted {a['name']}: {st2}")

# 3) 上传新 jar（名字带版本前缀，与原命名一致）
NAMES = {"26.1": "keleserverlink-26.1-fabric-1.0.3.jar", "26.2": "keleserverlink-26.2-fabric-1.0.3.jar",
         "26.3": "keleserverlink-26.3-fabric-1.0.3.jar", "26.4": "keleserverlink-26.4-fabric-1.0.3.jar"}
upurl = rel["upload_url"].split("{")[0]
for v, name in NAMES.items():
    path = rf"{BASE}\fabric-{v}\build\libs\keleserverlink-fabric-{v}-1.0.3.jar"
    data = open(path, "rb").read()
    st3, _ = req(f"{upurl}?name={name}", method="POST", data=data,
                 headers={"Content-Type": "application/java-archive"}, raw=True)
    print(f"uploaded {name}: {st3}")

# 4) 验证最终资产
st4, rel2 = req(f"https://api.github.com/repos/{REPO}/releases/tags/{TAG}")
for a in rel2["assets"]:
    print(f"  {a['name']}  {a['size']}B")
