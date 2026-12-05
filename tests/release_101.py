# -*- coding: utf-8 -*-
"""创建 GitHub Release v1.0.1 并上传 jar（幂等）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO, TAG = "szkele1145", "kele-serverlink", "v1.0.1"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.1.jar"
NAME = JAR.split("\\")[-1]

BODY = """Three connection modes, all verified on a real server.

## What's new in 1.0.1

**English**
- Built-in official QQ adapter (`type: onebot` + `onebot.mode: embedded`) now works end-to-end:
  receives **all** group messages (including ones that don't @ the bot), parses commands, replies via passive `msg_id`
- Fixed three bugs that made the official-protocol path unusable:
  1. JDK `sendText` silently failing when called from the WebSocket listener → no READY, kicked after 60 s
  2. Heartbeat task starved by the reconnect loop on a single-thread scheduler → no heartbeat at all
  3. Official `@<openid>` prefix (often followed by zero-width chars) breaking every command
- Virtual IDs are now 9 digits (`300000000+` users / `400000000+` groups) and **the same ID in groups and DMs** — previously groups used the raw openid while DMs used a virtual id, so binding could never match
- `#绑定群`: auto-bind the current group to a config slot without typing a group number
- `#klsl` links no longer carry `https://` (QQ blocks messages containing URLs); license text corrected to CC BY-NC-ND 4.0

**中文**
- 内置官方转接器（`type: onebot` + `onebot.mode: embedded`）端到端可用：收**全部**群消息（含不 @ 机器人的）、识别命令、被动回复
- 修掉三个让官方协议完全不可用的 bug：JDK sendText 在回调线程静默失败 / 心跳被重连循环饿死 / 官方 @&lt;openid&gt; 前缀（常带零宽字符）导致命令全失效
- 虚拟号改为 9 位且群聊/私聊同一个号（否则绑定永远对不上）
- 新增 `#绑定群`（自动绑定当前群，不用填群号）
- `#klsl` 链接去掉 https 协议头（QQ 会屏蔽）、许可证文案改为 CC BY-NC-ND 4.0

## 三种连接方式

| 配置 | 说明 |
|---|---|
| `onebot` + `mode: embedded` ⭐推荐 | 内置官方转接器，不需要任何外部程序 |
| `onebot` + `mode: external` | 连外部 OneBot（NapCat / Lagrange / gensokyo） |
| `type: ws` | 直连官方 WebSocket |

## 安装

1. jar 放 `mods/`
2. 启动一次生成 `config/keleserverlink/`
3. 改配置里的 `appid` / `secret`（embedded / ws）或 `host` / `port`（external）
4. 群里发 `#帮助`

needs **NeoForge 1.21.1** (21.1.x) + Java 21，**仅服务端**安装。
"""


def req(url, method="GET", data=None, ctype="application/json"):
    h = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
         "Accept": "application/vnd.github+json"}
    body = None
    if data is not None:
        if ctype == "application/json":
            body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        else:
            body = data
        h["Content-Type"] = ctype
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=180) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


# 删旧的同 tag release
try:
    st, old = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    if st == 200 and old:
        req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/{old['id']}", "DELETE")
        print("deleted old release")
except Exception as e:
    print("no old release:", e.__class__.__name__)

# 创建
st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
    "tag_name": TAG, "name": "v1.0.1 — 三种连接方式全部可用",
    "body": BODY, "draft": False, "prerelease": False,
})
print("create:", st, rel.get("html_url") if rel else "")
if st != 201:
    print("resp:", str(rel)[:400])
    raise SystemExit(1)

# 上传 jar
jar = io.open(JAR, "rb").read()
up = rel["upload_url"].split("{")[0]
st2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                 "application/java-archive")
print("upload:", st2, "| size:", (asset or {}).get("size"))
print("download:", (asset or {}).get("browser_download_url"))
