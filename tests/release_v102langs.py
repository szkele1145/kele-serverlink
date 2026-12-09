# -*- coding: utf-8 -*-
"""发布 v1.0.2langs（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2langs"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2langs.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2langs — 多语言支持（中文 / English）**

**English**
- New i18n system with built-in language packs (`zh_cn`, `en_us`) — 984 keys each.
- Switch the group language in chat: `#语言 en_us` (also `#language en_us`).
- Switch the global default language in game: `/kele language en_us`.
- Language is **per group** — one bot can serve different groups in different languages.
- Everything user-facing is translated: group commands and their replies, the help text,
  the broadcast wizard, status/TPS output, config check, project info, and more.

**中文**
- 新增多语言系统，内置语言包（`zh_cn`、`en_us`），各 984 条。
- 群里发 `#语言 en_us` 切换该群语言（也支持 `#language en_us`）。
- 游戏内 `/kele language en_us` 切换全局默认语言。
- 语言**按群生效** —— 同一个 bot 服务多个群时互不影响。
- 面向用户的文案全部可翻译：群命令与回复、帮助、定时广播向导、状态/TPS、
  配置检验、项目信息等。

**Default**
- Chinese (`zh_cn`) remains the default.

**Notes**
- Language packs live in the jar at `keleserverlink/lang/*.json` — you can tweak or
  extend them directly if you want.
"""


def req(url, method="GET", data=None, ctype="application/json"):
    h = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
         "Accept": "application/vnd.github+json"}
    body = None
    if data is not None:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8") if ctype == "application/json" else data
        h["Content-Type"] = ctype
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=300) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


exists = False
try:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    exists = st == 200
except Exception:
    exists = False

if exists:
    print("exists, reusing", rel.get("html_url"))
else:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
        "tag_name": TAG,
        "name": "v1.0.2langs — 多语言支持（中文 / English）",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")

for a in rel.get("assets", []):
    req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
    print("deleted old asset", a["name"])

jar = io.open(JAR, "rb").read()
up = rel["upload_url"].split("{")[0]
s2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                "application/java-archive")
print("upload:", s2, "| size:", (asset or {}).get("size"))
print("download:", (asset or {}).get("browser_download_url"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nreleases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                       for r in (rs or [])])
