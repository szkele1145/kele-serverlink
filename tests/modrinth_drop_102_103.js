const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const DROP = new Set(['flVRHsjz', 'MJjXBUgX']);   // 1.0.3 / 1.0.2

async function main() {
  const list = await (await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } })).json();
  console.log('before:', list.map(v => `${v.version_number}/${v.id}`).join(', '));
  for (const v of list) {
    if (!DROP.has(v.id)) continue;
    const d = await fetch(`${API}/version/${v.id}`, { method: 'DELETE', headers: { Authorization: TOKEN } });
    console.log('deleted', v.version_number, v.id, '->', d.status);
  }
  const after = await (await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } })).json();
  console.log('after:', after.map(v => `${v.version_number}/${v.id}/${v.status}`).join(', '));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(1); });
