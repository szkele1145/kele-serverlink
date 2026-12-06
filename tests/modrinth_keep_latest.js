const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

async function main() {
  const list = await (await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } })).json();
  console.log('versions:', list.map(v => `${v.version_number}/${v.id}/${v.date_published}`).join('\n          '));
  // 按发布时间排序，保留最新的一个
  const sorted = [...list].sort((a, b) => new Date(b.date_published) - new Date(a.date_published));
  const keep = sorted[0];
  console.log('keep:', keep.id, keep.date_published);
  for (const v of list) {
    if (v.id === keep.id) continue;
    const d = await fetch(`${API}/version/${v.id}`, { method: 'DELETE', headers: { Authorization: TOKEN } });
    console.log('deleted', v.id, '->', d.status);
  }
  const after = await (await fetch(`${API}/project/${PID}/version`, { headers: { Authorization: TOKEN } })).json();
  console.log('after:', after.map(v => `${v.version_number}/${v.id}`).join(', '));
}
main().catch(e => { console.error('FATAL', e.message); process.exit(1); });
