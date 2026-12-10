const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const BASE = 'F:/vibe coding工程/gugubot-qq-ws/';
const H = { Authorization: TOKEN };
// 学 JEI：三个 version 对象共用同一个 version_number（1.0.3），
// 每个对象一个 loader + 对应游戏版本 + 一个 jar。Modrinth 前端合并显示为一个版本。
const GROUPS = [
  { game: ['1.21.1'], loaders: ['neoforge'], file: 'keleserverlink-1.21.1-neoforge-1.0.3.jar' },
  { game: ['1.20.1'], loaders: ['forge'], file: 'keleserverlink-1.20.1-forge-1.0.3.jar' },
  { game: ['1.20.1'], loaders: ['fabric'], file: 'keleserverlink-1.20.1-fabric-1.0.3.jar' },
];
const CHANGELOG = 'v1.0.3 — QQ ⇄ Minecraft bridge.\n- #mcdr file bridge (no ports), multilingual, timed broadcasts, lag alert, leaderboard\n- NeoForge 1.21.1 + Forge/Fabric 1.20.1';
async function api(path, method='GET') {
  const r = await fetch(API + path, { method, headers: H });
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function main() {
  const list = await api(`/project/${PID}/version`);
  for (const v of list.filter(x => x.version_number === '1.0.3' || x.version_number.startsWith('1.0.3-'))) {
    await api(`/version/${v.id}`, 'DELETE');
  }
  console.log('old deleted');
  for (const g of GROUPS) {
    const data = { project_id: PID, name: 'v1.0.3', version_number: '1.0.3',
      changelog: CHANGELOG, game_versions: g.game, loaders: g.loaders,
      version_type: 'release', featured: false, status: 'listed',
      environment: 'server_only', file_parts: ['file0'], primary_file: 'file0', dependencies: [] };
    const fd = new FormData();
    fd.set('data', new Blob([JSON.stringify(data)], {type:'application/json'}), 'data');
    fd.set('file0', new Blob([fs.readFileSync(BASE + g.file)], {type:'application/java-archive'}), g.file);
    const r = await fetch(API + '/version', { method: 'POST', headers: H, body: fd });
    const t = await r.text();
    console.log(g.loaders[0], g.game[0], r.status, r.ok ? JSON.parse(t).id : t.slice(0,200));
  }
}
main();
