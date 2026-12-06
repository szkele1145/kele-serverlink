const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

async function main() {
  const r = await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } });
  const list = await r.json();
  console.log('before:', list.map(v => `${v.version_number}/${v.status}/${v.id}`).join(', '));
  for (const v of list) {
    if (v.version_number === '1.0.0') continue;
    const d = await fetch(`${API}/version/${v.id}`, { method: 'DELETE', headers: { Authorization: TOKEN } });
    const t = await d.text();
    console.log(`delete ${v.version_number} (${v.id}) ->`, d.status, t.slice(0, 200));
  }
  const r2 = await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } });
  const list2 = await r2.json();
  console.log('after:', list2.map(v => `${v.version_number}/${v.status}`).join(', '));
}
main().catch(e => { console.error('FATAL', e); process.exit(1); });
