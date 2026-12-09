# -*- coding: utf-8 -*-
"""发布 v1.0.2hotfix5（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2hotfix5"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2hotfix5.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2-hotfix4 — 文本泄露修复 + #mcdr 在线玩家名**

- Fixed literal `\\n` leaking in chat messages: 85 Chinese / 75 English keys had a literal
  backslash-n instead of a real newline (introduced when extracting strings from Java
  source). All replaced with real newlines.
- `#mcdr` now runs commands as a **real online player** by default (`mcdr.use_online_player`),
  so MCDR plugins that check "is the player online / has permission" accept the command.
  Set it to `false` to use `mcdr.executor_name` instead.
- `#mcdr` usage text no longer exposes the internal `KeleBot` admin requirement.

Note: MCDR parses the fake player line correctly (verified with MCDR 2.16's vanilla handler:
`content='!!MCDR reload all'`, `player='KeleBot'`, `is_player=True`). If commands still don't
run, MCDR is not reading the server's stdout pipe (e.g. wrapper/panel redirects it).
"""

CJK = """**v1.0.2-hotfix4 — 文本泄露修复 + #mcdr 在线玩家名**

- 修复聊天消息里字面 `\\n` 泄露：85 个中文 / 75 个英文 key 存的是字面反斜杠+n
  （从 Java 源码提取时产生），已全部替换成真换行。
- `#mcdr` 现在默认用**真实在线玩家名**执行命令（`mcdr.use_online_player`），
  绕过 MCDR 插件的「玩家是否在线 / 权限」检查。设为 false 则沿用 executor_name。
- `#mcdr` 用法文本不再暴露内部 KeleBot admin 要求。

注：MCDR 能正确解析伪造的玩家行（用 MCDR 2.16 vanilla handler 验证：
content='!!MCDR reload all', player='KeleBot', is_player=True）。
若命令仍不执行，说明 MCDR 没读到服务器 stdout 管道（如面板/包装脚本重定向了它）。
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
        "name": "v1.0.2-hotfix4 — 文本泄露修复",
        "body": CJK, "draft": False, "prerelease": False,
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
