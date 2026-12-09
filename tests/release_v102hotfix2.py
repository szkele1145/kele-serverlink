# -*- coding: utf-8 -*-
"""发布 v1.0.2hotfix2（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2hotfix2"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2hotfix2.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2-hotfix2 — 通用 #mcdr 回显（无需插件适配）**

**English**
- `#mcdr` command output is now captured for **any MCDR plugin** — no per-plugin adaptation needed.
- The mod redirects `System.out` (ConsoleTee); after a `#mcdr <cmd>` it opens a 10-second
  capture window, collects console output from MCDR/plugins, and forwards it to the group
  with a `[MCDR]` prefix. Noise (own fake player line, heartbeats, frames) is filtered.
- The previous approach (v1.0.2hotfix) required a customized updater plugin writing a reply
  file — that only worked for that one plugin. It has been removed.
- `#执行` still echoes its output as before.

**中文**
- `#mcdr` 执行结果现在对**任何 MCDR 插件**都能回显 —— 不需要逐个插件适配。
- mod 重定向 `System.out`（ConsoleTee），发出 `#mcdr <命令>` 后开 10 秒捕获窗，
  收集 MCDR 及插件的控制台输出，加 `[MCDR]` 前缀发回群里；
  自动过滤噪音（自己伪造的玩家行、心跳、帧日志）。
- 上一版（v1.0.2hotfix）依赖定制 updater 插件写回传文件 —— 只对那一个插件有效，
  已移除。
- `#执行` 的回显保持不变。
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
        "name": "v1.0.2-hotfix2 — 通用 #mcdr 回显",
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
