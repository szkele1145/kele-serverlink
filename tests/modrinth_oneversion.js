const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const BASE = 'F:/vibe coding工程/gugubot-qq-ws/';
const FILES = [
  'keleserverlink-1.21.1-neoforge-1.0.3.jar',
  'keleserverlink-1.20.1-forge-1.0.3.jar',
  'keleserverlink-1.20.1-fabric-1.0.3.jar',
];
const HEADERS = { Authorization: TOKEN };
async function api(path, method = 'GET') {
  const r = await fetch(API + path, { method, headers: HEADERS });
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function main() {
  const list = await api(`/project/${PID}/version`);
  for (const v of list.filter(x => x.version_number === '1.0.3' || x.version_number.startsWith('1.0.3-'))) {
    await api(`/version/${v.id}`, 'DELETE');
  }
  console.log('old deleted');

  // 1) 创建 version：先用 fabric 单文件 + 全部 loaders（这种组合已验证能通过校验）
  const data = {
    project_id: PID, name: 'v1.0.3', version_number: '1.0.3',
    changelog: 'v1.0.3 — QQ ⇄ Minecraft bridge. Three platform files in one version: NeoForge 1.21.1 / Forge 1.20.1 / Fabric 1.20.1.',
    game_versions: ['1.21.1', '1.20.1'],
    loaders: ['neoforge', 'forge', 'fabric'],
    version_type: 'release', featured: false, status: 'listed',
    environment: 'server_only', file_parts: ['file0'], primary_file: 'file0', dependencies: [],
  };
  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('file0', new Blob([fs.readFileSync(BASE + FILES[2])], { type: 'application/java-archive' }), FILES[2]);
  const r = await fetch(API + '/version', { method: 'POST', headers: HEADERS, body: fd });
  const txt = await r.text();
  console.log('create:', r.status, txt.slice(0, 200));
  if (!r.ok) return;
  const id = JSON.parse(txt).id;

  // 2) 追加另外两个文件
  for (const n of [FILES[0], FILES[1]]) {
    const fd2 = new FormData();
    fd2.set('data', new Blob([JSON.stringify({})], { type: 'application/json' }), 'data');
    fd2.set('file', new Blob([fs.readFileSync(BASE + n)], { type: 'application/java-archive' }), n);
    const r2 = await fetch(API + '/version/' + id + '/file', { method: 'POST', headers: HEADERS, body: fd2 });
    console.log('add', n, r2.status, (await r2.text()).slice(0, 120));
  }
  console.log('URL: https://modrinth.com/mod/keleserverlink/version/' + id);
}
main();
