/**
 * 上传 Modrinth v1.0.16（替换同版本号旧文件）+ 重新提交审核。
 */
const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const JAR = 'F:/vibe coding工程/gugubot-qq-ws/keleserverlink-1.21.1-neoforge-1.0.16.jar';
const jarName = JAR.split('/').pop();
const jar = fs.readFileSync(JAR);

const CHANGELOG = `**v1.0.16 — three connection modes, all verified / 三种连接方式全部可用**

**English**
- Built-in official adapter (\`onebot\` + \`onebot.mode: embedded\`) now works end-to-end: receives **all** group messages (including non-@ ones), parses commands, replies via passive \`msg_id\`
- Fixed three bugs that made the official path unusable: JDK \`sendText\` silently failing inside the WebSocket listener (no READY, kicked after 60 s); heartbeat starved by the reconnect loop; official \`@<openid>\` prefix (with zero-width chars) breaking every command
- Virtual IDs: 9 digits (\`300000000+\` users / \`400000000+\` groups) and **identical in groups and DMs** (previously groups used raw openid → binding never matched)
- New \`#绑定群\` (auto-bind current group, no group number needed)
- \`#klsl\` links without \`https://\` (QQ blocks URL messages); license text corrected to CC BY-NC-ND 4.0

**中文**
- 内置官方转接器端到端可用：收全部群消息（含不 @ 的）、识别命令、被动回复
- 修掉三个致命 bug：JDK sendText 在回调线程静默失败 / 心跳被重连循环饿死 / 官方 @&lt;openid&gt; 前缀导致命令全失效
- 虚拟号 9 位且群聊私聊同一个号（否则绑定永远对不上）
- 新增 #绑定群；#klsl 链接去协议头、许可证文案修正

**三种方式**：\`onebot+embedded\` ⭐推荐 / \`onebot+external\`（NapCat/Lagrange/gensokyo）/ \`ws\` 直连`;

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
  // 1) 删掉同版本号的旧版本（内容已变）
  const vs = await api(`/project/${PID}/version`);
  for (const v of vs.body || []) {
    if (v.version_number === '1.0.16') {
      const d = await api(`/version/${v.id}`, 'DELETE');
      console.log('deleted old 1.0.16:', d.status, v.id);
    }
  }

  // 2) 上传新 1.0.16
  const data = {
    project_id: PID,
    name: 'v1.0.16',
    version_number: '1.0.16',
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
  console.log('version upload:', r.status, txt.slice(0, 160));
  if (r.ok) {
    const v = JSON.parse(txt);
    console.log('VERSION OK: https://modrinth.com/mod/keleserverlink/version/' + v.id, '| file:', (v.files || []).map(f => f.filename).join(','));
  }

  // 3) 重新提交审核（内容变了需要重新排队）
  const s = await api(`/project/${PID}`, 'PATCH', { requested_status: 'approved' });
  console.log('resubmit:', s.status);

  const chk = await api(`/project/${PID}`);
  console.log('project:', chk.body.status, '| requested:', chk.body.requested_status);
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
