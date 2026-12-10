# -*- coding: utf-8 -*-
"""稳健版覆盖发布：带重试，先确保旧资产删干净，再逐个上传新资产。"""
import io
import json
import time
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO, TAG = "szkele1145", "kele-serverlink", "v1.0.3"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.3.jar"
PLUGIN = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr"


def req(url, method="GET", data=None, ctype="application/json", retries=6):
    h = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
         "Accept": "application/vnd.github+json"}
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
            last = e
            print(f"  retry {i+1}/{retries}: {type(e).__name__}: {e}")
            time.sleep(2 + i * 2)
    raise last


st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
print("release:", st)

# 删所有旧资产
for a in list(rel.get("assets", [])):
    req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
    print("deleted", a["name"])

# 重新取 upload_url（删资产后 rel 可能过期）
st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
up = rel["upload_url"].split("{")[0]

for path, ctype in ((JAR, "application/java-archive"),
                    (PLUGIN, "application/octet-stream")):
    name = path.split("\\")[-1]
    data = open(path, "rb").read()
    s, asset = req(up + "?name=" + urllib.parse.quote(name), "POST", data, ctype)
    print("upload", name, "->", s, "| size:", (asset or {}).get("size"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
for r in rs or []:
    if r.get("tag_name") == TAG:
        print("FINAL", TAG, [(a["name"], a["size"]) for a in r["assets"]])
