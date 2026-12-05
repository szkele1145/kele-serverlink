# -*- coding: utf-8 -*-
"""给已发布的 GitHub Release 补英文描述（中英双语）。"""
import io
import json
import sys
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO, TAG = "szkele1145", "kele-serverlink", "v1.0.0"

H = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
     "Accept": "application/vnd.github+json"}


def req(url, method="GET", data=None):
    body = json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None
    h = dict(H)
    if body is not None:
        h["Content-Type"] = "application/json"
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=120) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


BODY = """QQ ⇄ Minecraft two-way chat bridge as a single NeoForge mod. No MCDReforged, no RCON, no extra ports.

## Quick start

1. Drop the jar into `mods/`
2. Start the server once → generates `config/keleserverlink/` (`config.yml` + `keleserverlink.log`)
3. Edit one section:
   - **OneBot (recommended)**: `type: onebot` + fill `host` / `port` / `token`
   - **QQ official bot**: `type: ws` + fill `appid` / `secret`

Send `#帮助` in your group to verify.

## Features

- Two-way chat: QQ→MC via system chat packets (no chat-validation errors on offline servers); MC→QQ via templates
- Binding / unbinding / whitelist (vanilla `/whitelist`)
- Queries without RCON: `#玩家列表`, `#TPS`, `#状态`
- Remote execution `#执行` with a high-risk command blacklist
- Voting (say "关服" to start; 同意/反对 to vote; passing runs the action)
- Ban words / keywords / todos / active whitelist / leaderboards
- Broadcasts: joins & leaves (cooldown), advancements, deaths, server start/stop
- Scheduled announcements, TPS lag alerts, recall notices, unbound check, config validation, startup commands
- Runtime toggles (`#关键词 on/off` etc.), hot reload with validation
- Own log file next to the config

## Notes

- Requires **NeoForge 1.21.1** (21.1.x), Java 21
- **Server-side only** — clients install nothing
- Commands and messages are in Chinese

---

## 中文

QQ ⇄ Minecraft **双向**聊天互通 —— 单个 NeoForge mod，不需要 MCDReforged 插件，不用开 RCON，不占端口。

**三步安装**：jar 放 `mods/` → 启动一次生成 `config/keleserverlink/` → 改配置里 `type` 那一处（onebot 填 host/port/token，或 ws 填 appid/secret）。然后群里发 `#帮助` 验证。

**功能**：双向聊天（离线服不报聊天验证错误）、绑定/解绑/白名单（原版 /whitelist）、免 RCON 查询与执行（#玩家列表 / #TPS / #状态 / #执行）、投票（发「关服」发起）、违禁词/关键词/待办/活跃白名单/排行榜、进出（可配冷却）/成就/死亡/开关机播报、定时广播、卡顿告警、撤回提示、未绑定检查、配置检验、启动指令、运行时开关、热重载。

**说明**：需要 NeoForge 1.21.1 + Java 21；**仅服务端**需要安装；命令与提示为中文；日志在 `config/keleserverlink/keleserverlink.log`。

完整说明见仓库 README。
"""

st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
print("release found:", st, rel["id"])
st2, rel2 = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/{rel['id']}", "PATCH",
                {"body": BODY})
print("updated:", st2, "| has EN:", "Quick start" in (rel2 or {}).get("body", ""))
