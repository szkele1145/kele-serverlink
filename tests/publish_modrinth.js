const fs = require('fs');
const path = require('path');

const TOKEN_FILE = 'F:/vibe coding工程/sfx/.mrtoken';
const REPO = 'F:/vibe coding工程/gugubot-qq-ws';
const JAR = path.join(REPO, 'keleserverlink-1.21.1-neoforge-1.0.0.jar');
const ICON = path.join(REPO, 'modrinth_icon.png');
const SLUG = 'keleserverlink';
const API = 'https://api.modrinth.com/v2';

const token = fs.readFileSync(TOKEN_FILE, 'utf8').trim();
const jar = fs.readFileSync(JAR);
const icon = fs.readFileSync(ICON);
const jarName = path.basename(JAR);

const DESCRIPTION =
  'QQ ⇄ Minecraft chat bridge as a single NeoForge mod. Two QQ backends (OneBot v11 / official WS). ' +
  'No RCON, no listening port on the mod side. Binding, whitelist, commands, TPS, votes, achievements.';

const BODY = `# kele's ServerLink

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

\`\`\`yaml
connector:
  QQ:
    connection:
      type: onebot   # onebot | ws
\`\`\`

### 1. \`onebot\`（推荐）
连接任意 OneBot v11 服务端（NapCat / Lagrange 等）。mod 作为 **WebSocket 客户端主动连出去**，不监听任何端口。OneBot 侧提供真实 QQ 号时，绑定与加白直接可用。

### 2. \`ws\`
直连 QQ 官方开放平台 WebSocket（需要 AppID / Secret）。官方只给 openid，本 mod 用虚拟号映射（用户 \`100000xxx\`、群 \`200000xxx\`）自动对应配置里的群号，也支持 \`#绑群\` 手动指定。

## 功能

- **双向聊天**：QQ→MC 走系统消息包（离线服不再报「聊天验证错误」）；MC→QQ 走可配置模板
- **绑定**：\`#绑定\` / \`#解绑\` / \`#绑定列表\` / \`#我是谁\`；同一游戏 ID 不会被两个账号占用
- **白名单**：调用**原版** \`/whitelist\`，绑定自动加白、解绑自动移白
- **查询（免 RCON）**：\`#玩家列表\`、\`#TPS\`、\`#状态\`
- **远程执行**：\`#执行 <命令>\`，输出回传 QQ，内置高危命令黑名单
- **投票**：群里发「关服」发起，\`同意\`/\`反对\` 表决，通过自动执行
- **群管理**：\`#违禁词\`、\`#关键词\`、\`#待办\`、\`#活跃白名单\`、\`#排行\`
- **播报**：进出（可配冷却防重连刷屏）、成就、死亡、开关机
- **定时广播**、**卡顿告警**、**撤回提示**、**未绑定检查**、**配置检验**、**启动指令**
- **运行时开关**：\`#关键词 开启/关闭\`（违禁词/待办/投票/绑定/广播/告警同）
- \`#重载配置\` 热重载 + 热校验，\`#检查更新\`，\`#klsl\` 项目信息与免责声明

## 文件位置

\`\`\`
config/keleserverlink/
├─ config.yml            # 配置（每项都有中文注释）
├─ keleserverlink.log    # 本 mod 日志（排障就看这个，超 5MB 轮转）
├─ players.json          # 绑定数据
└─ active_whitelist.json # 活跃白名单
\`\`\`

## 说明

- 需要 **NeoForge 1.21.1**（21.1.x）、Java 21
- **仅服务端**需要安装，客户端不用装（QQ 消息以系统聊天包注入）
- 客户端装 ChatImage 等可解析 CICode 的 mod 后，\`chat_image: true\` 能在游戏里看 QQ 图片
- 语言：命令与提示为中文

## 反馈

QQ 群：1129543042
`;

const CHANGELOG = `**v1.0.0 — 首个版本**

QQ ⇄ Minecraft 双向互通，单个 NeoForge mod，不需要 MCDReforged。

- 双后端：OneBot v11（主动连出去，不占端口）/ QQ 官方开放平台 WS
- 免 RCON：在线玩家、TPS、远程执行全部走服务端内部调用
- QQ→MC 系统消息包注入（离线服不再报「聊天验证错误」）
- 绑定 / 解绑 / 白名单（原版 /whitelist）/ 违禁词 / 关键词 / 待办 / 活跃白名单 / 排行榜
- 投票系统（关键词驱动，通过后自动执行）
- 播报：进出（可配冷却）、成就、死亡、开关机
- 定时广播、卡顿告警、撤回提示、未绑定检查、配置检验、启动指令、检查更新
- 运行时开关（#关键词 开启/关闭 等）
- #重载配置 热重载 + 热校验、#klsi 项目信息与免责声明
- 独立日志 config/keleserverlink/keleserverlink.log（与配置同目录）
- 已通过真机端到端验证（真实 NeoForge 服务器 + OneBot 模拟器），投票逻辑 34 条断言全过`;

const PROJECT_ID = 'fhBFPXUb';   // 已创建的草稿项目 id（草稿按 slug 查询会 404）

async function main() {
  if (PROJECT_ID) {
    const r = await fetch(`${API}/project/${PROJECT_ID}`, { headers: { Authorization: token } });
    if (r.ok) {
      const p = await r.json();
      console.log('PROJECT FOUND:', p.slug, p.id, 'status=', p.status);
      return await uploadVersion(p.id);
    }
    console.log('project id lookup failed:', r.status);
  }
  const chk = await fetch(`${API}/project/${SLUG}`);
  if (chk.status === 200) {
    const p = await chk.json();
    console.log('PROJECT EXISTS:', p.slug, p.id, 'status=', p.status);
    return await uploadVersion(p.id);
  }
  console.log('project not found, creating draft...');

  const data = {
    title: "kele's ServerLink",
    slug: SLUG,
    description: DESCRIPTION,
    body: BODY,
    project_type: 'mod',
    client_side: 'unsupported',   // 纯服务端注入，客户端无需安装
    server_side: 'required',
    categories: ['utility', 'management'],
    license_id: 'MIT',
    source_url: 'https://github.com/szkele1145/kele-serverlink',
    issues_url: 'https://github.com/szkele1145/kele-serverlink/issues',
    // 必须显式 draft：Modrinth 现在要求项目先建草稿、再单独提交审核
    is_draft: true,
    initial_versions: [],
  };

  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('icon', new Blob([icon], { type: 'image/png' }), 'icon.png');

  const r = await fetch(`${API}/project`, {
    method: 'POST',
    headers: { Authorization: token },
    body: fd,
  });
  const text = await r.text();
  console.log('create status:', r.status);
  console.log('response:', text.slice(0, 700));
  if (!r.ok) process.exit(1);
  const j = JSON.parse(text);
  console.log('PROJECT CREATED:', `https://modrinth.com/mod/${j.slug}`, 'id=', j.id, 'status=', j.status);
  await uploadVersion(j.id);
}

async function uploadVersion(projectId) {
  // Modrinth 新版：创建版本用 POST /v2/version，multipart 的 data 段是 JSON
  const data = {
    project_id: projectId,
    name: 'v1.0.0',
    version_number: '1.0.0',
    changelog: CHANGELOG,
    game_versions: ['1.21.1'],
    loaders: ['neoforge'],
    version_type: 'release',
    featured: false,
    status: 'draft',
    environment: 'server_only',
    file_parts: ['file0'],
    primary_file: 'file0',
    dependencies: [],
  };
  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('file0', new Blob([jar], { type: 'application/java-archive' }), jarName);

  const r = await fetch(API + '/version', {
    method: 'POST',
    headers: { Authorization: token },
    body: fd,
  });
  const text = await r.text();
  console.log('version status:', r.status);
  console.log('response:', text.slice(0, 500));
  if (r.ok) {
    const j = JSON.parse(text);
    console.log('VERSION OK: https://modrinth.com/mod/' + SLUG + '/version/' + j.id);
    console.log('NOTE: 项目与版本目前是 draft，需在 Modrinth 后台提交审核后才会公开');
    return j;
  }
  return null;
}

main().catch((e) => {
  console.error('FATAL', e);
  process.exit(1);
});
