/**
 * 上传 Modrinth 的 1.0.1hotfix2 版本（版本号不变，用 hotfix 后缀）。
 */
const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const JAR = 'F:/vibe coding工程/gugubot-qq-ws/keleserverlink-1.21.1-neoforge-1.0.1hotfix2.jar';
const jarName = JAR.split('/').pop();
const jar = fs.readFileSync(JAR);

const CHANGELOG = `**v1.0.1-hotfix2**

**English**
- Images and stickers in game chat are now **clickable buttons** (\`[图片]\`, aqua + underlined): clicking opens the picture in your browser (hover shows the full URL). MC asks for confirmation first — turn that off in Options → Chat Settings → Prompt on Links.
- Official market-face XML (\`<faceType=6,faceId=...>\`) is no longer dumped into game chat — replaced with \`[表情包]\`.
- Achievement broadcasts carry the mod namespace for non-vanilla ones: \`[增强]（create）\`.
- Online time is flushed every 60 s and again on shutdown, so a crash no longer loses the whole session.

**中文**
- 游戏内图片/表情变成**可点击按钮**（\`[图片]\`，青色下划线），点击在浏览器打开，悬停显示完整链接。MC 客户端会先弹确认框，可在「选项 → 聊天设置 → 链接提示」关掉。
- 官方表情包的 XML（\`<faceType=6,faceId=...>\`）不再原样进游戏，替换成 \`[表情包]\`。
- 非原版成就播报带 mod 标识：\`[增强]（create）\`。
- 在线时长每 60 秒落盘 + 关服兜底，崩溃不再丢失整段时长。`;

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
  const vs = await api(`/project/${PID}/version`);
  console.log('existing:', (vs.body || []).map(v => `${v.version_number}/${v.id}`).join(', '));
  const dup = (vs.body || []).find(v => v.version_number === '1.0.1hotfix2');
  if (dup) {
    console.log('1.0.1hotfix2 already exists, deleting old one', dup.id);
    await api(`/version/${dup.id}`, 'DELETE');
  }

  const data = {
    project_id: PID,
    name: 'v1.0.1-hotfix2',
    version_number: '1.0.1hotfix2',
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
  console.log('upload:', r.status, txt.slice(0, 140));
  if (r.ok) {
    const v = JSON.parse(txt);
    console.log('VERSION OK: https://modrinth.com/mod/keleserverlink/version/' + v.id,
      '| file:', (v.files || []).map(f => f.filename).join(','));
  }

  const s = await api(`/project/${PID}`, 'PATCH', { requested_status: 'approved' });
  console.log('resubmit:', s.status);
  const chk = await api(`/project/${PID}`);
  console.log('project:', chk.body.status, '| requested:', chk.body.requested_status);
  const after = await api(`/project/${PID}/version`);
  console.log('final:', (after.body || []).map(v => `${v.version_number}/${v.status}`).join(', '));
}

main().catch((e) => { console.error('FATAL', e.message); process.exit(1); });
