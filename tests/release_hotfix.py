# -*- coding: utf-8 -*-
"""删除 v1.0.2 / v1.0.3 的 GitHub Release，创建 v1.0.1hotfix。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.1hotfix"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.1hotfix.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.1-hotfix — 成就播报带 mod 标识**

**English**
- Achievement broadcasts now carry the mod namespace for non-vanilla ones:
  `Aubegrise 达成了成就 [增强]（create）` instead of a bare `[增强]`
  (many mods name achievements with very short words that are meaningless
  out of context). Vanilla achievements stay unchanged.
- Online-time tracking is now flushed to disk every 60 s and once more on
  server shutdown, so a crash / force-kill no longer loses the whole session
  (previously only `PlayerLoggedOutEvent` settled it).

**中文**
- 成就播报对非原版成就追加 mod 标识：`[增强]（create）`，原版保持不变
  （mod 的成就名常是「增强」「开始」这类短词，脱离 mod 上下文看不懂）。
- 在线时长改为每 60 秒落盘 + 关服兜底结算，崩溃/强杀不再丢失整段时长
  （之前只在玩家登出事件里结算）。
"""


def req(url, method="GET", data=None, ctype="application/json"):
    h = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
         "Accept": "application/vnd.github+json"}
    body = None
    if data is not None:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8") if ctype == "application/json" else data
        h["Content-Type"] = ctype
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=180) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


# 1) 删除 v1.0.2 / v1.0.3
st, releases = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
for r in releases or []:
    tag = r.get("tag_name", "")
    if tag in ("v1.0.2", "v1.0.3"):
        try:
            s, _ = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/{r['id']}", "DELETE")
            print("deleted release", tag, "->", s)
        except Exception as e:
            print("delete failed", tag, e)

# 2) 已存在则跳过，否则创建
exists = False
try:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    exists = st == 200 and rel is not None
except Exception:
    exists = False

if exists:
    print("release exists, skip create")
else:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
        "tag_name": TAG,
        "name": "v1.0.1-hotfix — 成就播报带 mod 标识 + 在线时长防丢",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")
    if st != 201:
        raise SystemExit(1)

# 3) 上传 jar
have = [a["name"] for a in rel.get("assets", [])]
if NAME in have:
    print("asset exists, skip upload")
else:
    jar = io.open(JAR, "rb").read()
    up = rel["upload_url"].split("{")[0]
    s2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                    "application/java-archive")
    print("upload:", s2, "| size:", (asset or {}).get("size"))

# 4) 核对
st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nfinal releases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                             for r in (rs or [])])
