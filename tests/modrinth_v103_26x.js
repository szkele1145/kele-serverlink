const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const BASE = 'F:/vibe coding工程/gugubot-qq-ws/';
// 26.x 四版本：JEI 风格——同一 version_number 1.0.3 下多个 version 对象，
// 每个对象自己的 game_versions，避免笛卡尔积。
const VERSIONS = [
  { gv: ['26.1'], name: 'keleserverlink-26.1-fabric-1.0.3.jar', path: BASE + 'fabric-26.1/build/libs/keleserverlink-fabric-26.1-1.0.3.jar' },
  { gv: ['26.2'], name: 'keleserverlink-26.2-fabric-1.0.3.jar', path: BASE + 'fabric-26.2/build/libs/keleserverlink-fabric-26.2-1.0.3.jar' },
  { gv: ['26.3'], name: 'keleserverlink-26.3-fabric-1.0.3.jar', path: BASE + 'fabric-26.3/build/libs/keleserverlink-fabric-26.3-1.0.3.jar' },
  { gv: ['26.4'], name: 'keleserverlink-26.4-fabric-1.0.3.jar', path: BASE + 'fabric-26.4/build/libs/keleserverlink-fabric-26.4-1.0.3.jar' },
];
const CHANGELOG = 'v1.0.3 — Minecraft 26.x support (Fabric).\n- Same feature set as 1.20.1/1.21.1 builds: QQ chat bridge, death/advancement notices, /kele command, update check\n- New MC 26.x server API adapted (Mojang-official names, no obfuscation mappings)\n- Requires Java 25 (bundled with MC 26.x server)';

async function api(path, method = 'GET') {
  const r = await fetch(API + path, { method, headers: { Authorization: TOKEN } });
  const t = await r.text(); return t ? JSON.parse(t) : null;
}
async function main() {
  const list = await api(`/project/${PID}/version`);
  const existing26 = list.filter(v => v.version_number === '1.0.3'
    && v.game_versions.some(g => g.startsWith('26.')));
  for (const v of existing26) {
    await api(`/version/${v.id}`, 'DELETE');
    console.log('deleted existing 26.x version', v.id, v.game_versions.join(','));
  }
  for (const s of VERSIONS) {
    const data = { project_id: PID, name: 'v1.0.3', version_number: '1.0.3',
      changelog: CHANGELOG, game_versions: s.gv, loaders: ['fabric'],
      version_type: 'release', featured: false, status: 'listed',
      environment: 'server_only', file_parts: ['file0'], primary_file: 'file0', dependencies: [] };
    const fd = new FormData();
    fd.set('data', new Blob([JSON.stringify(data)], {type:'application/json'}), 'data');
    fd.set('file0', new Blob([fs.readFileSync(s.path)], {type:'application/java-archive'}), s.name);
    const r = await fetch(API + '/version', { method: 'POST', headers: { Authorization: TOKEN }, body: fd });
    const t = await r.text();
    console.log(s.gv[0], r.status, r.ok ? ('OK ' + JSON.parse(t).id) : t.slice(0, 200));
  }
  const final = await api(`/project/${PID}/version`);
  console.log('final versions:', final.map(v => `${v.version_number}[${v.loaders}-${v.game_versions.join('/')}]`).join('  '));
}
main().catch(e => { console.error('FATAL', e); process.exit(1); });
