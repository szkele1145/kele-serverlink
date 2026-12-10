const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const BASE = 'F:/vibe coding工程/gugubot-qq-ws/';
// Modrinth 一个 version 的多个文件必须都带该 loader 的元数据，
// 所以三个平台各建一个 version（版本号用 1.0.3 / 1.0.3-forge / 1.0.3-fabric）。
const VERSIONS = [
  { v: '1.0.3', game: ['1.21.1'], loaders: ['neoforge'], name: 'keleserverlink-1.21.1-neoforge-1.0.3.jar' },
  { v: '1.0.3-forge', game: ['1.20.1'], loaders: ['forge'], name: 'keleserverlink-1.20.1-forge-1.0.3.jar' },
  { v: '1.0.3-fabric', game: ['1.20.1'], loaders: ['fabric'], name: 'keleserverlink-1.20.1-fabric-1.0.3.jar' },
];
const CHANGELOG = 'v1.0.3 — QQ ⇄ Minecraft bridge (one release, three platform builds).\n- #mcdr file bridge (no ports), multilingual, timed broadcasts, lag alert, leaderboard, recall linkage\n- NeoForge 1.21.1 / Forge 1.20.1 / Fabric 1.20.1';
async function api(path, method = 'GET') {
  const r = await fetch(API + path, { method, headers: { Authorization: TOKEN } });
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function main() {
  const list = await api(`/project/${PID}/version`);
  for (const s of VERSIONS) {
    const dup = list.find(v => v.version_number === s.v);
    if (dup) { await api(`/version/${dup.id}`, 'DELETE'); console.log('deleted', s.v); }
    const data = { project_id: PID, name: 'v' + s.v, version_number: s.v,
      changelog: CHANGELOG, game_versions: s.game, loaders: s.loaders,
      version_type: 'release', featured: false, status: 'listed',
      environment: 'server_only', file_parts: ['file0'], primary_file: 'file0', dependencies: [] };
    const fd = new FormData();
    fd.set('data', new Blob([JSON.stringify(data)], {type:'application/json'}), 'data');
    fd.set('file0', new Blob([fs.readFileSync(BASE + s.name)], {type:'application/java-archive'}), s.name);
    const r = await fetch(API + '/version', { method: 'POST', headers: { Authorization: TOKEN }, body: fd });
    const t = await r.text();
    console.log(s.v, r.status, r.ok ? ('OK ' + JSON.parse(t).id) : t.slice(0, 150));
  }
}
main();
