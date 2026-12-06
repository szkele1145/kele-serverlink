# -*- coding: utf-8 -*-
"""清理 GitHub：删除所有 Release，只建一个 v1.0.0。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.0"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.0.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.0 — 首个正式版：一个 mod 搞定 QQ ⇄ Minecraft**

**三种连接方式，任选其一**

| 配置 | 说明 |
|---|---|
| `onebot` + `mode: embedded` ⭐ | 内置官方 QQ 机器人转接器，不需要任何外部程序 |
| `onebot` + `mode: external` | 连外部 OneBot 服务端（NapCat / Lagrange / gensokyo） |
| `type: ws` | 直连 QQ 官方 WebSocket |

**功能**

- 双向聊天：MC ↔ QQ 群，支持图片（游戏内向显示 / QQ 侧可配 CICode）
- 绑定系统：`#绑定` `#解绑` `#绑定列表` `#我是谁`，可自动加白名单
- 群管理：`#绑定群`（自动填当前群）、`#设置群名`、`#违禁词` `#关键词` `#待办` `#投票`
- 服务器查询：`#在线` `#TPS` `#排行` `#执行` `#状态` `#配置检验` `#检查更新`
- 自动化：定时广播、TPS 卡顿告警（含恢复后补发）、开服指令
- 玩家成就/死亡/进出播报（中文，含 mod 成就）
- 配置热重载（`#重载配置` / `/kele reload`）
- 自带日志：`config/keleserverlink/keleserverlink.log`

**安装（懒人版）**

1. jar 放服务端 `mods/`
2. 启动一次，生成 `config/keleserverlink/config.yml`（注释很详细）
3. 只改一处：填 `appid` / `secret`（embedded 或 ws）或 `host` / `port`（external）
4. 群里发 `#帮助`

需要 **NeoForge 1.21.1**（21.1.x）+ **Java 21**，**仅服务端**安装。

---

**English**

Single NeoForge 1.21.1 server-side mod bridging QQ and Minecraft chat.
Three modes: built-in official adapter (`onebot`+`embedded`, recommended),
external OneBot server (`onebot`+`external`), or direct official WebSocket (`ws`).
Binding, commands, votes, keyword/banned-word filters, todo list, scheduled
broadcasts, TPS lag alerts, achievements/deaths in Chinese, hot config reload.
Config at `config/keleserverlink/config.yml` — well commented, change one spot.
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


# 1) 删除所有既有 Release
st, releases = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("existing releases:", len(releases or []))
for r in releases or []:
    try:
        s, _ = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/{r['id']}", "DELETE")
        print("  deleted", r.get("tag_name"), "->", s)
    except Exception as e:
        print("  delete failed", r.get("tag_name"), e)

# 2) 建 v1.0.0
st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
    "tag_name": TAG,
    "name": "v1.0.0 — 首个正式版",
    "body": BODY,
    "draft": False,
    "prerelease": False,
})
print("create:", st, rel.get("html_url") if rel else str(rel)[:200])
if st != 201:
    raise SystemExit(1)

# 3) 上传 jar
jar = io.open(JAR, "rb").read()
up = rel["upload_url"].split("{")[0]
s2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                "application/java-archive")
print("upload:", s2, "| size:", (asset or {}).get("size"))
print("download:", (asset or {}).get("browser_download_url"))

# 4) 核对
st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nfinal releases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                             for r in (rs or [])])
