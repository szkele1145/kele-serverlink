# kele's ServerLink

QQ / Telegram / Discord ⇄ Minecraft **two-way** chat bridge as a **single server-side mod**. No MCDReforged, no RCON, no extra ports. Runs on **Fabric 26.1–26.4 / 1.20.1, Forge 1.20.1 and NeoForge 1.21.1**.

## 3-step install

1. Drop the jar into your server's `mods/` folder
2. Start the server once → it generates `config/keleserverlink/` (`config.yml` with inline comments + its own log)
3. Edit **one section** of `config.yml`, then send `#帮助` in your group chat to verify

## Connectors (enable any combination)

### QQ · `onebot` (recommended)
Connects to any OneBot v11 implementation (NapCat / Lagrange / gensokyo). The mod is a **WebSocket client that dials out** — it never listens on a port. Real QQ numbers from the OneBot side make binding and whitelisting work out of the box.

```yaml
connector:
  QQ:
    connection:
      type: onebot
      host: 127.0.0.1
      port: 15630
      token: ""
    permissions:
      group_ids: ["123456789"]
```

### QQ · official bot, embedded converter (nothing else to install)
Have a QQ official bot (AppID/Secret from q.qq.com) but don't want to run NapCat? The mod ships a built-in converter — set `mode: embedded` and you're done, fully in-process.

```yaml
connector:
  QQ:
    connection:
      type: onebot
      onebot:
        mode: embedded
      official:
        appid: "your-appid"
        secret: "your-secret"
```

The official API only exposes openids, so the mod maps them to **stable virtual ids** (users `300xxxxxx`, groups `400xxxxxx` — same id across group chat and DMs, persisted across restarts). Use `#我是谁` to look yours up.

### QQ · direct official (`ws`)
Same official bot, native semantics, no OneBot layer: `type: ws` + `appid` / `secret`. Pick either this or `embedded` — don't enable both.

### Telegram

```yaml
connector:
  Telegram:
    enable: true
    token: "123456:ABC-DEF..."
    proxy: ""                        # optional, for regions that need it
    permissions:
      group_ids: ["-1001234567890"]  # chat ids are negative
```

### Discord

```yaml
connector:
  Discord:
    enable: true
    token: "MTA..."
    guild_ids: ["1234567890"]        # server id
    permissions:
      group_ids: ["9876543210"]      # channel id
```

> Remember to enable **Message Content Intent** in the Discord Developer Portal, or the bot can't read messages.

## In-game commands (v1.0.4)

| Command | Purpose |
|---|---|
| `/kele test` | One-shot self-check: version, config, language, per-platform connection state, bindings, data dir — read-only, no admin needed |
| `/kele setconfig <path> <value>` | Edit config **in game**, hot reload, sensitive keys blocked |
| `/kele language <zh_cn\|en_us>` | Switch language, **persisted to config.yml** |
| `/kele status` / `/kele reload` | Status panel / hot reload |

`/kele test` shows a fixed tri-state line per platform: **connected** / **enabled but down** / **not enabled** — so "not enabled" is never mistaken for a failure.

## Features

- **Two-way chat** on every enabled platform; QQ→MC is injected as a system chat packet (no "chat validation error" on offline servers)
- **Binding**: `#绑定` / `#解绑` / `#绑定列表` / `#我是谁`; one game ID can't be claimed by two accounts
- **Whitelist**: drives the **vanilla** `/whitelist` — bind adds, unbind removes
- **Queries without RCON**: `#玩家列表`, `#TPS`, `#状态` — read from server memory directly
- **Remote execution**: `#执行 <command>` with output sent back to chat, plus a high-risk command blacklist (`stop` / `ban` / …)
- **Voting**: say "关服" to start a vote, others reply "同意"/"反对"
- **Group tools**: ban-words, keywords, todos, leaderboards (`#排行 在线|发言|死亡`), active whitelist
- **Broadcasts**: joins/leaves (with cooldown), advancements, deaths, server start/stop
- Scheduled announcements, TPS lag alerts, recall notices, unbound-player check, config validation, startup commands
- Runtime toggles: `#关键词 开启/关闭` (same pattern for everything else)
- `#重载配置` hot reload with validation, `#检查更新`, `#klsl` project info

## MCDR companion plugin (server hosting multiple MC servers)

`kele_mod_updater.mcdr` (v1.1, in the GitHub release assets) runs on your MCDR panel: trigger an update from any connected chat and it **auto-detects each server's game version + loader**, downloads the matching jar, backs up the old one (including legacy-named jars) and reloads.

## Why a mod instead of an MCDR plugin

| | Traditional MCDR plugin | This mod |
|---|---|---|
| Dependencies | Plugin framework + prerequisites | Just this one mod |
| Online players / TPS | Requires RCON | **Reads server memory directly** |
| Remote command execution | Requires RCON | **Calls the command system directly** |
| Ports | Often needs a management port | **Zero listening ports on the mod side** |

RCON is an externally exposed admin port many panel hosts forbid; this mod does everything through in-process calls.

## Notes

- **Server-side only** — clients install nothing (optional: a ChatImage-like client mod + `chat_image: true` renders QQ images in game)
- Requires **Java 21** (1.20.1 / 1.21.1) or **Java 25** (26.x)
- Windows / Linux, single-port panel hosts welcome

## Links

Source code and issue tracker are linked in this project's sidebar. QQ support group: **1129543042**

## Credits

This mod's design and approach were inspired by the **GUGUBot** MCDReforged plugin — a long-standing QQ-to-Minecraft chat bridge. Special thanks to the GUGUBot project, its author, and the community around it.

---

# kele's ServerLink（中文）

QQ / Telegram / Discord ⇄ Minecraft **双向**聊天互通 —— 单个服务端 mod，**不需要** MCDR、不需要 RCON、不占端口。支持 **Fabric 26.1–26.4 / 1.20.1、Forge 1.20.1、NeoForge 1.21.1**。

## 三步安装

1. 把 jar 放进服务端 `mods/`
2. 启动一次服务器 → 自动生成 `config/keleserverlink/`（`config.yml` 每项都有中文注释 + mod 独立日志）
3. 改配置里的一小段，然后群里发 `#帮助` 验证

## 接入方式（任意组合开启）

### QQ · OneBot（推荐）
连接任意 OneBot v11 实现（NapCat / Lagrange / gensokyo）。mod 作为 **WebSocket 客户端主动连出去**，不监听任何端口。OneBot 侧提供真实 QQ 号时，绑定与白名单开箱即用。

```yaml
connector:
  QQ:
    connection:
      type: onebot
      host: 127.0.0.1
      port: 15630
      token: ""
    permissions:
      group_ids: ["123456789"]
```

### QQ · 官方机器人 + 内置转接器（什么都不用装）
有官方机器人（q.qq.com 申请的 AppID/Secret）但不想跑 NapCat？mod 内置官方转接器，`mode: embedded` 填上凭证即可，全程进程内转换。

```yaml
connector:
  QQ:
    connection:
      type: onebot
      onebot:
        mode: embedded
      official:
        appid: "你的AppID"
        secret: "你的AppSecret"
```

官方协议只给 openid，本 mod 映射成**稳定的虚拟号**（用户 `300xxxxxx`、群 `400xxxxxx`——同一个人群里和私聊同号，重启不变）。`#我是谁` 可查自己的虚拟号。

### QQ · 直连官方（`ws`）
同样用官方机器人，走官方原生语义、不经过 OneBot 层：`type: ws` + `appid` / `secret`。与 `embedded` 二选一，不要同时开。

### Telegram

```yaml
connector:
  Telegram:
    enable: true
    token: "123456:ABC-DEF..."
    proxy: ""                        # 可选，需要的地区填 http 代理
    permissions:
      group_ids: ["-1001234567890"]  # chat id 是负数
```

### Discord

```yaml
connector:
  Discord:
    enable: true
    token: "MTA..."
    guild_ids: ["1234567890"]        # 服务器 ID
    permissions:
      group_ids: ["9876543210"]      # 频道 ID
```

> 记得到 Discord Developer Portal 打开 **Message Content Intent**，否则 bot 收不到消息内容。

## 游戏内命令（v1.0.4）

| 命令 | 作用 |
|---|---|
| `/kele test` | 一键自检：版本/配置/语言/各平台连接/绑定数/数据目录，全只读、不限管理员 |
| `/kele setconfig <路径> <值>` | **游戏内改配置**，热重载，敏感项拒绝修改 |
| `/kele language <zh_cn\|en_us>` | 切换语言，**写回 config.yml**，重启保持 |
| `/kele status` / `/kele reload` | 状态面板 / 热重载 |

`/kele test` 对每个平台固定输出三态：**已连接** / **已启用但未连接** / **未启用**——没启用不会被误判成故障。

## 功能

- **双向聊天**：所有已启用平台互通；QQ→MC 走系统消息包（离线服不报「聊天验证错误」）
- **绑定**：`#绑定` / `#解绑` / `#绑定列表` / `#我是谁`，一个游戏 ID 不会被两个账号绑定
- **白名单**：调用**原版** `/whitelist`，绑定自动加白、解绑自动移白
- **查询（免 RCON）**：`#玩家列表`、`#TPS`、`#状态`，直接读服务端内存
- **远程执行**：`#执行 <命令>`，输出回传群聊，内置高危命令黑名单（`stop` / `ban` / …）
- **投票**：群里发「关服」发起，`同意`/`反对` 表决，通过自动执行
- **群管理**：违禁词、关键词、待办、排行榜（`#排行 在线|发言|死亡`）、活跃白名单
- **播报**：进出（可配冷却）、成就、死亡、开关机
- 定时广播、卡顿告警、撤回提示、未绑定检查、配置检验、启动指令
- 运行时开关：`#关键词 开启/关闭`（其余功能同模式）
- `#重载配置` 热重载 + 热校验、`#检查更新`、`#klsl` 项目信息

## MCDR 配套插件（多服面板）

`kele_mod_updater.mcdr`（v1.1，GitHub Release 资产里有）装在 MCDR 面板上：群里发一条命令即可给**所有服**自动更新 mod——插件自动识别每台服的游戏版本和加载器、下载对应 jar、备份旧版（含旧命名格式的 jar）并热重载。

## 为什么是 mod 而不是 MCDR 插件

| | 传统 MCDR 插件 | 本 mod |
|---|---|---|
| 依赖 | 插件框架 + 多个前置 | 只装这一个 mod |
| 查在线玩家 / TPS | 需要开 RCON | **直接读服务端内存** |
| 远程执行命令 | 需要开 RCON | **直接调命令系统** |
| 端口占用 | 常需额外管理端口 | **mod 侧零监听端口**（单端口面板服可用） |

RCON 是对外暴露的管理端口，很多面板服不允许开启；本 mod 全部能力走服务端内部调用。

## 说明

- **仅服务端**安装，客户端不用装（可选：客户端装 ChatImage 类 mod + `chat_image: true` 可在游戏里看 QQ 图片）
- 需要 **Java 21**（1.20.1 / 1.21.1）或 **Java 25**（26.x）
- Windows / Linux 都行，单端口面板服可用

## 链接

源码与 Issue 见项目侧边栏。反馈 QQ 群：**1129543042**

## 致谢

本模组的产品思路与功能设计参考了 MCDReforged 插件 **GUGUBot** —— 一个在 MC 服务器上长期运行的 QQ 与 Minecraft 聊天互通方案。特别感谢 GUGUBot 项目及其作者提出的原始思路，以及围绕它形成的社区。
