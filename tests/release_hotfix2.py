# -*- coding: utf-8 -*-
"""发布 v1.0.1hotfix2（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.1hotfix2"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.1hotfix2.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.1-hotfix2 — 修复 WS 断线后永久卡死**

**English**
- Critical fix: after the official gateway sent `op:7` (reconnect request), the client aborted the socket but its `closed.await()` had no timeout, and JDK's `WebSocket.abort()` does not guarantee an `onClose`/`onError` callback. The reconnect loop therefore never got control again: heartbeats failed forever and no reconnect happened for hours.
  - `connectOnce` now waits with a 15 s timeout and polls a `reconnectRequested` flag, aborting and returning so the outer backoff loop can run.
  - `op:7`, heartbeat-send failures and invalid sessions all set that flag.

**中文**
- 关键修复：官方网关下发 `op:7`（要求重连）后，客户端虽然 abort 了 socket，但 `closed.await()` 没有超时，且 JDK 的 `WebSocket.abort()` **不保证**触发 `onClose`/`onError` 回调 —— 重连循环永远拿不回控制权，表现就是心跳一直失败、几小时都连不上。
  - `connectOnce` 改为每 15 秒醒一次，轮询 `reconnectRequested` 标志，需要重连就主动 abort 并返回，让外层退避循环继续。
  - `op:7`、心跳发送失败、会话失效三条路径都会置这个标志。

**其他**
- 图片/表情在游戏内是可点击按钮（点击开浏览器）
- 官方表情包 XML 替换为 `[表情包]`
- 非原版成就播报带 mod 标识
- 在线时长每 60 秒落盘 + 关服兜底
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
        "name": "v1.0.1-hotfix2 — WS 断线永久卡死修复",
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
