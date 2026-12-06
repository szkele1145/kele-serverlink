/**
 * 清理 Modrinth：删除所有版本，只上传 1.0.0。
 */
const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const JAR = 'F:/vibe coding工程/gugubot-qq-ws/keleserverlink-1.21.1-neoforge-1.0.0.jar';
const jarName = JAR.split('/').pop();
const jar = fs.readFileSync(JAR);

const CHANGELOG = `**v1.0.0 — first stable release**

**English**
Single server-side NeoForge 1.21.1 mod bridging QQ and Minecraft.
Three connection modes: built-in official adapter (\`onebot\` + \`embedded\`, recommended — no external program needed), external OneBot server (\`onebot\` + \`external\`: NapCat / Lagrange / gensokyo), or direct official WebSocket (\`type: ws\`).

Features: bidirectional chat (images supported), account binding with optional auto-whitelist, group commands (\`#绑定\` \`#在线\` \`#TPS\` \`#排行\` \`#执行\` \`#状态\` …), banned-word / keyword filters, todo list, votes, scheduled broadcasts, TPS lag alerts with post-recovery summary, achievement/death/join-leave broadcasts in Chinese, hot config reload, and a dedicated log file.

Install: drop the jar in \`mods/\`, start once to generate \`config/keleserverlink/config.yml\` (heavily commented), fill appid/secret (or host/port), then run \`#帮助\` in your group.

**中文**
单文件 NeoForge 1.21.1 服务端 mod，打通 QQ 群与 MC 聊天。
三种连接方式：内置官方转接器（\`onebot\` + \`embedded\`，推荐，不需要任何外部程序）、外部 OneBot 服务端（\`onebot\` + \`external\`：NapCat / Lagrange / gensokyo）、直连官方 WebSocket（\`type: ws\`）。

功能：双向聊天（支持图片）、账号绑定（可自动加白名单）、群内命令、违禁词与关键词、待办、投票、定时广播、TPS 卡顿告警（恢复后补发总结）、成就/死亡/进出播报（中文）、配置热重载、独立日志文件。

安装：jar 放 \`mods/\`，启动一次生成 \`config/keleserverlink/config.yml\`（注释齐全），填 appid/secret（或 host/port），群里发 \`#帮助\`。`;

async function api(path, method = 'GET', body = null) {
  const headers = { Authorization: TOKEN };
  let payload;
  if (body !== null) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const r = await fetch(API + path, { method, headers, body: payload });
  const t = await r.text();
  return { status: r.status, body: t ? JSON.parse(t) : null };
}

async function main() {
  // 1) 删所有版本
  const vs = await api(`/project/${PID}/version`);
  const list = vs.body || [];
  console.log('existing versions:', list.map(v => v.version_number).join(', ') || '(none)');
  for (const v of list) {
    try {
      const d = await api(`/version/${v.id}`, 'DELETE');
      console.log('  deleted', v.version_number, '->', d.status);
    } catch (e) {
      console.log('  delete failed', v.version_number, e.message);
    }
  }

  // 2) 上传 1.0.0
  const data = {
    project_id: PID,
    name: 'v1.0.0',
    version_number: '1.0.0',
    changelog: CHANGELOG,
    game_versions: ['1.21.1'],
    loaders: ['neoforge'],
    version_type: 'release',
    featured: false,
    status: 'listed',
    environment: 'server_only',
    file_parts: ['file0'],
    primary_file: 'file0',
    dependencies: [],
  };
  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('file0', new Blob([jar], { type: 'application/java-archive' }), jarName);
  const r = await fetch(API + '/version', { method: 'POST', headers: { Authorization: TOKEN }, body: fd });
  const txt = await r.text();
  console.log('upload:', r.status, txt.slice(0, 150));
  if (r.ok) {
    const v = JSON.parse(txt);
    console.log('VERSION OK: https://modrinth.com/mod/keleserverlink/version/' + v.id,
      '| file:', (v.files || []).map(f => f.filename).join(','));
  }

  // 3) 重新提交审核
  const s = await api(`/project/${PID}`, 'PATCH', { requested_status: 'approved' });
  console.log('resubmit:', s.status);

  // 4) 核对
  const chk = await api(`/project/${PID}`);
  console.log('project:', chk.body.status, '| requested:', chk.body.requested_status);
  const after = await api(`/project/${PID}/version`);
  console.log('final versions:', (after.body || []).map(v => v.version_number + '/' + v.status).join(', '));
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
