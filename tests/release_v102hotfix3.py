# -*- coding: utf-8 -*-
"""发布 v1.0.2hotfix3（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2hotfix3"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2hotfix3.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2-hotfix3 — #mcdr 命令根本没送达 MCDR（真凶）**

**English**
- Root cause found: NeoForge wraps `System.out` into its logging system, so the fake player
  line became `[STDOUT/]: [com.kele.serverlink.command.CommandSystem:handleMcdr:948]:
  [HH:mm:ss] [Server thread/INFO]: <KeleBot> cmd`. MCDR's VanillaHandler matches the line
  start exactly, could not parse a player, and **ignored the command entirely** — even with
  KeleBot in the admin list.
- Fix: write the fake player line straight to the process stdout via
  `FileDescriptor.out` (ConsoleTee.rawOut()), bypassing all NeoForge/ConsoleTee wrapping.
- Verified output is now exactly `[HH:mm:ss] [Server thread/INFO]: <KeleBot> !!klsl status`.
  MCDR should now execute any `#mcdr` command normally.

**中文**
- 真凶：NeoForge 把 `System.out` 包进日志系统，伪造的玩家聊天行变成
  `[STDOUT/]: [com.kele...:handleMcdr:948]: [HH:mm:ss] [Server thread/INFO]: <KeleBot> cmd`。
  MCDR 的 VanillaHandler 精确匹配行首，解析不出 player，**命令根本没被 MCDR 接收**
  —— 哪怕 KeleBot 已在 admin 列表里也没用。
- 修复：用 `FileDescriptor.out` 直写进程裸 stdout（ConsoleTee.rawOut()），
  绕过 NeoForge 和 ConsoleTee 的包装。
- 实测输出已是精确的 `[HH:mm:ss] [Server thread/INFO]: <KeleBot> !!klsl status`。
  现在 `#mcdr` 应该能让 MCDR 正常执行任意命令。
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
        "name": "v1.0.2-hotfix3 — #mcdr 命令送达修复",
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
