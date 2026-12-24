const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

const SUMMARY = 'QQ / Telegram / Discord ⇄ Minecraft 双向聊天互通的服务端模组，支持播报、绑定、白名单、命令、投票等，无需 RCON。';

async function main() {
  const p = await (await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } })).json();
  console.log('old description:', JSON.stringify(p.description));

  // 1) description（Modrinth 的「摘要」字段叫 description）
  let r = await fetch(`${API}/project/${PID}`, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify({ description: SUMMARY }),
  });
  console.log('patch description:', r.status);

  // 2) body：把只讲 QQ 的地方补上 TG/DC（英文 + 中文）
  let body = p.body;
  const enOld = 'QQ ⇄ Minecraft **two-way** chat bridge as a **single NeoForge mod**. No MCDReforged, no RCON, no extra ports.';
  const enNew = 'QQ / Telegram / Discord ⇄ Minecraft **two-way** chat bridge as a **single server-side mod**. No MCDReforged, no RCON, no extra ports.';
  const zhOld = 'QQ ⇄ Minecraft **双向**聊天互通 —— 单个 NeoForge mod，**不需要** MCDReforged 插件。';
  const zhNew = 'QQ / Telegram / Discord ⇄ Minecraft **双向**聊天互通 —— 单个服务端模组，**不需要** MCDReforged 插件。';
  if (body.includes(enOld)) body = body.replace(enOld, enNew);
  if (body.includes(zhOld)) body = body.replace(zhOld, zhNew);

  // 英文说明段补一句多平台
  const enNotes = '- Requires **NeoForge 1.21.1** (21.1.x) and Java 21';
  const enNotesNew = '- Platforms: **QQ** (OneBot v11 or the official open platform), **Telegram** (Bot API), **Discord** (Gateway) — enable any combination in `config.yml`\n- Requires **Java 21** (1.20.1 / 1.21.1) or **Java 25** (26.x)';
  if (body.includes(enNotes)) body = body.replace(enNotes, enNotesNew);

  const zhNotes = '- 需要 **NeoForge 1.21.1**（21.1.x）、Java 21';
  const zhNotesNew = '- 支持平台：**QQ**（OneBot v11 或官方开放平台）、**Telegram**（Bot API）、**Discord**（Gateway），可在 `config.yml` 里任意组合开启\n- 需要 **Java 21**（1.20.1 / 1.21.1）或 **Java 25**（26.x）';
  if (body.includes(zhNotes)) body = body.replace(zhNotes, zhNotesNew);

  r = await fetch(`${API}/project/${PID}`, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify({ body }),
  });
  console.log('patch body:', r.status);

  const v = await (await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } })).json();
  console.log('new description:', JSON.stringify(v.description));
  console.log('has Telegram:', v.body.includes('Telegram'), '| has Discord:', v.body.includes('Discord'));
  console.log('has GUGUBot:', v.body.includes('GUGUBot'));
}
main().catch(e => { console.error('FATAL', e); process.exit(1); });
