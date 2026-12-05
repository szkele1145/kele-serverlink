/**
 * Modrinth 项目描述（中英双语）+ 版本 changelog。
 *
 * 单独抽出来：发布脚本（publish_modrinth.js）和更新脚本（modrinth_update.js）
 * 共用同一份文本，避免「改了发布脚本忘了更新脚本」导致内容不一致。
 *
 * 顺序：英文在前（Modrinth 主要受众），中文在后 —— 两边内容对等，
 * 不是机翻摘要而是分别写的完整说明。
 */

const BODY = `# kele's ServerLink

QQ ⇄ Minecraft **two-way** chat bridge as a **single NeoForge mod**. No MCDReforged, no RCON, no extra ports.

## 3-step install

1. Drop the jar into your server's \`mods/\` folder
2. Start the server once → it generates \`config/keleserverlink/\` (\`config.yml\` + \`keleserverlink.log\`)
3. Edit **one section** of \`config.yml\`:
   - **OneBot (recommended)**: \`type: onebot\` + fill \`host\` / \`port\` / \`token\`
   - **QQ official bot**: \`type: ws\` + fill \`appid\` / \`secret\`

Then send \`#帮助\` in your QQ group to verify.

## Why a mod instead of a server plugin

| | Traditional MCDR plugin | This mod |
|---|---|---|
| Dependencies | Plugin framework + several prerequisites | Just this one mod |
| Online players / TPS | Requires RCON | **Reads server memory directly** |
| Remote command execution | Requires RCON | **Calls the command system directly** |
| Ports | Usually needs an extra management port | **Zero listening ports on the mod side** |

RCON is an externally exposed admin port that many panel hosts forbid. This mod
does all of it through in-process calls — **no RCON needed**.

## Two QQ backends (pick one)

\`\`\`yaml
connector:
  QQ:
    connection:
      type: onebot   # onebot | ws
\`\`\`

### 1. \`onebot\` (recommended)
Connects to any OneBot v11 server (NapCat / Lagrange / etc.). The mod is a
**WebSocket client that dials out** — it never listens on a port. When the
OneBot side exposes real QQ numbers, binding and whitelist work out of the box.

### 2. \`ws\`
Direct connection to the QQ Open Platform WebSocket (needs AppID / Secret).
The official API only exposes openids, so the mod maps them to virtual ids
(users \`100000xxx\`, groups \`200000xxx\`) that correspond to the group numbers
in your config. \`#绑群\` lets you bind manually.

## Features

- **Two-way chat**: QQ→MC is injected as a system chat packet (no "chat validation
  error" on offline servers); MC→QQ uses configurable templates
- **Binding**: \`#绑定\` / \`#解绑\` / \`#绑定列表\` / \`#我是谁\`; one game ID can't be
  claimed by two accounts
- **Whitelist**: uses the **vanilla** \`/whitelist\` command; bind adds, unbind removes
- **Queries without RCON**: \`#玩家列表\`, \`#TPS\`, \`#状态\`
- **Remote execution**: \`#执行 <command>\` with output sent back to QQ and a
  high-risk command blacklist
- **Voting**: say "关服" in the group to start a vote, others reply "同意"/"反对";
  passing votes run their action automatically
- **Group tools**: \`#违禁词\`, \`#关键词\`, \`#待办\`, \`#活跃白名单\`, \`#排行\`
- **Broadcasts**: joins/leaves (with cooldown), advancements, deaths, server
  start/stop
- **Scheduled announcements**, **TPS lag alerts**, **message-recall notices**,
  **unbound-player check**, **config validation**, **startup commands**
- **Runtime toggles**: \`#关键词 开启/关闭\` (same for ban-words / todos / votes /
  binding / announcements / alerts)
- \`#重载配置\` hot reload with validation, \`#检查更新\`, \`#klsl\` project info

## File layout

\`\`\`
config/keleserverlink/
├─ config.yml            # every option documented
├─ keleserverlink.log    # this mod's own log (rotates at 5 MB)
├─ players.json          # binding data
└─ active_whitelist.json # active players list
\`\`\`

## Notes

- Requires **NeoForge 1.21.1** (21.1.x) and Java 21
- **Server-side only** — clients install nothing (messages arrive as system chat)
- With a client-side ChatImage-like mod and \`chat_image: true\`, QQ images render in game
- Commands and messages are in Chinese

## Links

- Source: https://github.com/szkele1145/kele-serverlink
- Issues: https://github.com/szkele1145/kele-serverlink/issues

---

# kele's ServerLink（中文）

QQ ⇄ Minecraft **双向**聊天互通 —— 单个 NeoForge mod，**不需要** MCDReforged 插件。

## 三步安装

1. 把 jar 放进服务端 \`mods/\`
2. 启动一次服务器 → 生成 \`config/keleserverlink/\`（\`config.yml\` + \`keleserverlink.log\`）
3. 改配置里那一处：
   - **OneBot（推荐）**：\`type: onebot\` + 填 \`host\` / \`port\` / \`token\`
   - **QQ 官方机器人**：\`type: ws\` + 填 \`appid\` / \`secret\`

然后群里发 \`#帮助\` 验证。

## 为什么是 mod 而不是服务端插件

| | 传统 MCDR 插件 | 本 mod |
|---|---|---|
| 依赖 | 插件框架 + 多个前置 | 只装这一个 mod |
| 查在线玩家 / TPS | 需要开 RCON | **直接读服务端内存** |
| 远程执行命令 | 需要开 RCON | **直接调命令系统** |
| 端口占用 | 常需额外管理端口 | **mod 侧零监听端口**（单端口面板服可用） |

RCON 是对外暴露的管理端口，很多面板服不允许开启。本 mod 把这些能力改成服务端内部调用，全功能不需要 RCON。

## 两种 QQ 接入方式（配置二选一）

### 1. \`onebot\`（推荐）
连接任意 OneBot v11 服务端（NapCat / Lagrange 等）。mod 作为 **WebSocket 客户端主动连出去**，不监听任何端口。OneBot 侧提供真实 QQ 号时，绑定与加白直接可用。

### 2. \`ws\`
直连 QQ 官方开放平台 WebSocket（需要 AppID / Secret）。官方只给 openid，本 mod 用虚拟号映射（用户 \`100000xxx\`、群 \`200000xxx\`）自动对应配置里的群号，也支持 \`#绑群\` 手动指定。

## 功能

- **双向聊天**：QQ→MC 走系统消息包（离线服不再报「聊天验证错误」）；MC→QQ 走可配置模板
- **绑定**：\`#绑定\` / \`#解绑\` / \`#绑定列表\` / \`#我是谁\`
- **白名单**：调用**原版** \`/whitelist\`，绑定自动加白、解绑自动移白
- **查询（免 RCON）**：\`#玩家列表\`、\`#TPS\`、\`#状态\`
- **远程执行**：\`#执行 <命令>\`，输出回传 QQ，内置高危命令黑名单
- **投票**：群里发「关服」发起，\`同意\`/\`反对\` 表决，通过自动执行
- **群管理**：\`#违禁词\`、\`#关键词\`、\`#待办\`、\`#活跃白名单\`、\`#排行\`
- **播报**：进出（可配冷却）、成就、死亡、开关机
- **定时广播**、**卡顿告警**、**撤回提示**、**未绑定检查**、**配置检验**、**启动指令**
- **运行时开关**：\`#关键词 开启/关闭\`（违禁词/待办/投票/绑定/广播/告警同）
- \`#重载配置\` 热重载 + 热校验，\`#检查更新\`，\`#klsl\` 项目信息与免责声明

## 文件位置

\`\`\`
config/keleserverlink/
├─ config.yml            # 配置（每项都有中文注释）
├─ keleserverlink.log    # 本 mod 日志（超 5MB 轮转）
├─ players.json          # 绑定数据
└─ active_whitelist.json # 活跃白名单
\`\`\`

## 说明

- 需要 **NeoForge 1.21.1**（21.1.x）、Java 21
- **仅服务端**需要安装，客户端不用装
- 客户端装 ChatImage 等可解析 CICode 的 mod 后，\`chat_image: true\` 能在游戏里看 QQ 图片
- 命令与提示为中文

## 反馈

QQ 群：1129543042
`;

const CHANGELOG = `**v1.0.0 — first release / 首个版本**

**English**
- Two backends: OneBot v11 (dials out, no listening port) / QQ Open Platform WS
- No RCON: online players, TPS and remote command execution via in-process calls
- QQ→MC injected as system chat packets (no chat-validation errors on offline servers)
- Binding / unbinding / whitelist (vanilla \`/whitelist\`) / ban words / keywords / todos / active whitelist / leaderboards
- Voting system (keyword-driven, runs its action when passed)
- Broadcasts: joins & leaves (with cooldown), advancements, deaths, server start/stop
- Scheduled announcements, TPS lag alerts, message-recall notices, unbound check, config validation, startup commands
- Runtime toggles (\`#关键词 on/off\`, etc.)
- Hot reload with validation, project info command
- Own log file \`config/keleserverlink/keleserverlink.log\` next to the config
- Verified end-to-end on a real NeoForge server + OneBot mock; vote logic covered by 34 assertions

**中文**
- 双后端：OneBot v11（主动连出去，不占端口）/ QQ 官方开放平台 WS
- 免 RCON：在线玩家、TPS、远程执行全部走服务端内部调用
- QQ→MC 系统消息包注入（离线服不再报「聊天验证错误」）
- 绑定 / 解绑 / 白名单（原版 /whitelist）/ 违禁词 / 关键词 / 待办 / 活跃白名单 / 排行榜
- 投票系统（关键词驱动，通过后自动执行）
- 播报：进出（可配冷却）、成就、死亡、开关机
- 定时广播、卡顿告警、撤回提示、未绑定检查、配置检验、启动指令
- 运行时开关（#关键词 开启/关闭 等）
- #重载配置 热重载 + 热校验、#klsl 项目信息与免责声明
- 独立日志 config/keleserverlink/keleserverlink.log（与配置同目录）
- 已通过真机端到端验证（真实 NeoForge 服务器 + OneBot 模拟器），投票逻辑 34 条断言全过
`;

const DESCRIPTION =
  'QQ ⇄ Minecraft two-way chat bridge as a single NeoForge mod. Two QQ backends ' +
  '(OneBot v11 / official WS). No RCON, no listening port on the mod side. ' +
  'Binding, whitelist, commands, TPS, voting, achievements. 单 mod 实现 QQ 与 MC 双向互通。';

module.exports = { BODY, CHANGELOG, DESCRIPTION };
