# -*- coding: utf-8 -*-
"""发布 v1.0.2hotfix6（GitHub + 内嵌插件单独资产）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2hotfix6"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2hotfix6.jar"
PLUGIN = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2-hotfix6 — #mcdr 文件桥接（无端口，自动安装插件）**

**English**
- `#mcdr` no longer fakes player chat (blocked by panel stdout prefixes). It now uses a
  **file bridge** — no ports opened. The mod checks a handshake (`plugin_ready`) in
  `config/keleserverlink/mcdr_bridge.json`.
- If the bridge plugin is missing: the mod offers to install its **bundled plugin** into the
  MCDR `plugins/` directory (the parent of the server dir). Requires confirmation: reply
  `#mcdr install`. Restart MCDR afterwards.
- The plugin runs commands via MCDR's `execute_command()` with a **console command source**
  (works with no players online — remote rollback works while you are away).
- Results are written back to the file and forwarded to the QQ group (no stdout parsing).
- The bundled plugin merges the previous updater plus the bridge; it does not open any port.

**中文**
- `#mcdr` 不再伪造玩家聊天（面板给 stdout 加前缀会破坏解析），改用**文件桥接**，不占用端口。
  mod 检测 `config/keleserverlink/mcdr_bridge.json` 里的握手 `plugin_ready`。
- 没装桥接插件时：mod 会询问是否把**内置插件**装进 MCDR 的 `plugins/`（服务器目录的上一级）。
  需二次确认，回复 `#mcdr install`，之后重启 MCDR。
- 插件用 MCDR 的 `execute_command()` 以 **console 身份**执行 —— **无人在线也能回档**（异地可用）。
- 执行结果写回文件，mod 转发到 QQ 群（不依赖 stdout 解析）。
- 内置插件 = 原 updater + 桥接，不占用任何端口。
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
        "name": "v1.0.2-hotfix6 — #mcdr 文件桥接（无端口）",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")

for a in rel.get("assets", []):
    req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
    print("deleted old asset", a["name"])

up = rel["upload_url"].split("{")[0]
for path, ctype in ((JAR, "application/java-archive"),
                    (PLUGIN, "application/octet-stream")):
    name = path.split("\\")[-1]
    s, asset = req(up + "?name=" + urllib.parse.quote(name), "POST",
                   io.open(path, "rb").read(), ctype)
    print("upload", name, "->", s, "| size:", (asset or {}).get("size"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nreleases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                       for r in (rs or [])])
