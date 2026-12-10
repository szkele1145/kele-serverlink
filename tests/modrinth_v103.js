const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const JAR = 'F:/vibe coding工程/gugubot-qq-ws/keleserverlink-1.21.1-neoforge-1.0.3.jar';
const DROP = new Set([
  '1.0.2hotfix', '1.0.2hotfix2', '1.0.2hotfix3',
  '1.0.2hotfix4', '1.0.2hotfix5', '1.0.2hotfix6',
]);

const CHANGELOG = `v1.0.3 — stable release merging hotfix1-6.
- #mcdr file bridge (no ports), works with no players online
- Multilingual zh_cn / en_us, persisted
- Config diff migration on update
- Online time flush, lag alert, achievement i18n, clickable images, WS reconnect fix
- Bundled MCDR bridge plugin included in the release`;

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
  const list = (await api(`/project/${PID}/version`)).body;
  console.log('before:', list.map(v => v.version_number).join(', '));

  // 上传 1.0.3（若已存在先删）
  const dup = list.find(v => v.version_number === '1.0.3');
  if (dup) {
    console.log('delete old 1.0.3', (await api(`/version/${dup.id}`, 'DELETE')).status);
  }
  const data = {
    project_id: PID, name: 'v1.0.3', version_number: '1.0.3',
    changelog: CHANGELOG, game_versions: ['1.21.1'], loaders: ['neoforge'],
    version_type: 'release', featured: false, status: 'listed',
    environment: 'server_only', file_parts: ['file0'], primary_file: 'file0',
    dependencies: [],
  };
  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('file0', new Blob([fs.readFileSync(JAR)], { type: 'application/java-archive' }),
    'keleserverlink-1.21.1-neoforge-1.0.3.jar');
  const up = await fetch(API + '/version', { method: 'POST', headers: { Authorization: TOKEN }, body: fd });
  const txt = await up.text();
  console.log('upload:', up.status, txt.slice(0, 120));
  if (up.ok) {
    const v = JSON.parse(txt);
    console.log('VERSION OK:', 'https://modrinth.com/mod/keleserverlink/version/' + v.id);
  }

  // 删除 hotfix1-6
  const after = (await api(`/project/${PID}/version`)).body;
  for (const v of after) {
    if (DROP.has(v.version_number)) {
      const r = await api(`/version/${v.id}`, 'DELETE');
      console.log('deleted', v.version_number, '->', r.status);
    }
  }
  await api(`/project/${PID}`, 'PATCH', { requested_status: 'approved' });
  const final = (await api(`/project/${PID}/version`)).body;
  console.log('final:', final.map(v => v.version_number).join(', '));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(1); });
