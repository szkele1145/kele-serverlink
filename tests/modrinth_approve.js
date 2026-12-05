const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const VID = 'gEdd0vVz';

async function tryPatch(label, url, body) {
  try {
    const r = await fetch(url, {
      method: 'PATCH',
      headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    });
    const t = await r.text();
    console.log(label, '->', r.status, t.slice(0, 260));
    return r.ok;
  } catch (e) {
    console.log(label, 'ERR', e.message);
    return false;
  }
}

async function main() {
  // 1) 项目状态：草稿 -> approved
  await tryPatch('project status=approved', `${API}/project/${PID}`, { status: 'approved' });
  // 2) 版本状态：draft -> listed
  await tryPatch('version status=listed', `${API}/version/${VID}`, { status: 'listed' });

  // 3) 复查当前状态
  const r = await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } });
  if (r.ok) {
    const p = await r.json();
    console.log('project now:', p.status, '| published:', p.published, '| slug:', p.slug);
  }
  const vr = await fetch(`${API}/version/${VID}`, { headers: { Authorization: TOKEN } });
  if (vr.ok) {
    const v = await vr.json();
    console.log('version now:', v.status, '| files:', (v.files || []).length);
  }
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
