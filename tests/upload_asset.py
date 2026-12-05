# -*- coding: utf-8 -*-
"""把 jar 上传到已存在的 GitHub Release（幂等：先删同名 asset 再传）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO, TAG = "szkele1145", "kele-serverlink", "v1.0.0"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.0.jar"
NAME = JAR.split("\\")[-1]

H = {
    "Authorization": "token " + TOKEN,
    "User-Agent": "kele-serverlink",
    "Accept": "application/vnd.github+json",
}


def req(url, method="GET", data=None, ctype="application/json"):
    h = dict(H)
    if data is not None and ctype == "application/json":
        data = json.dumps(data).encode("utf-8")
    if data is not None:
        h["Content-Type"] = ctype
    r = urllib.request.Request(url, data=data, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=180) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


# 1) 取 release
st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
if st != 200:
    print("release not found:", st)
    raise SystemExit(1)
print("release:", rel["html_url"], "id=", rel["id"])

# 2) 删同名 asset
for a in rel.get("assets", []):
    if a["name"] == NAME:
        req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
        print("deleted existing asset", a["id"])

# 3) 上传
with io.open(JAR, "rb") as f:
    jar_bytes = f.read()
print("jar bytes:", len(jar_bytes))
up = rel["upload_url"].split("{")[0]
url = up + "?name=" + urllib.parse.quote(NAME)
st2, asset = req(url, "POST", jar_bytes, "application/java-archive")
print("upload:", st2)
if asset:
    print("download:", asset.get("browser_download_url"))
    print("size:", asset.get("size"))
