# -*- coding: utf-8 -*-
"""追加发布 v1.0.11（不删除旧 Release / 旧资产）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO, TAG = "szkele1145", "kele-serverlink", "v1.0.11"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.11.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.11 — 修复 `/kele help` 与 MCDR 自动更新插件**

**English**
- Fixed `/kele help` returning "Incorrect argument for command": the root command existed but no subcommands were registered
- Added `/kele help|reload|status`
- Version strings synced (mods.toml / build.gradle / `/kele` / `#检查更新` all report 1.0.11)
- Bundled tool fix: MCDR auto-updater plugin (see repo `tools/mcdr-updater`) — its entry module name now matches the plugin id, and `get_data_folder()` is treated as a string (MCDR 2.16)

**中文**
- 修 `/kele help` 报「Incorrect argument for command」：根命令注册了但没注册任何子命令
- 新增 `/kele help|reload|status`
- 版本号统一（mods.toml / build.gradle / `/kele` / `#检查更新` 都显示 1.0.11）
- 配套 MCDR 自动更新插件修复（入口名、get_data_folder 返回 str）

---

前序版本说明见 v1.0.1。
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


# 追加：仅在不存在时创建（不删旧 release）
exists = False
try:
    st, old = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    exists = st == 200
except Exception:
    exists = False

if exists:
    print("release already exists, skip create")
    rel = old
else:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
        "tag_name": TAG, "name": "v1.0.11 — /kele 子命令修复 + 更新插件修复",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")
    if st != 201:
        print(str(rel)[:400])
        raise SystemExit(1)

# 资产：已存在同名则跳过
have = [a["name"] for a in rel.get("assets", [])]
if NAME in have:
    print("asset exists, skip upload")
else:
    jar = io.open(JAR, "rb").read()
    up = rel["upload_url"].split("{")[0]
    st2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                     "application/java-archive")
    print("upload:", st2, "| size:", (asset or {}).get("size"))
    print("download:", (asset or {}).get("browser_download_url"))
