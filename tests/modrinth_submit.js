const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

async function main() {
  // 提交审核：requested_status = approved（"Public" 可见性）
  // 注意：status 是审核员字段，普通用户 PATCH 会被静默忽略（之前 204 但仍是 draft）
  const r = await fetch(`${API}/project/${PID}`, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify({ requested_status: 'approved' }),
  });
  console.log('submit for review:', r.status, (await r.text()).slice(0, 200));

  const chk = await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } });
  if (chk.ok) {
    const p = await chk.json();
    console.log('status:', p.status, '| requested_status:', p.requested_status,
                '| published:', p.published);
  }
  // 公开可见性复查
  const pub = await fetch(`${API}/project/keleserverlink`);
  console.log('public api:', pub.status);
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
