const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

async function patch(body, label) {
  const r = await fetch(`${API}/project/${PID}`, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const t = await r.text();
  console.log(label, '->', r.status, t.slice(0, 300));
  return r.ok;
}

async function main() {
  // 补齐审核必需的项目链接字段（创建时传了但服务端未保存 → source_url=null）
  await patch({
    source_url: 'https://github.com/szkele1145/kele-serverlink',
    issues_url: 'https://github.com/szkele1145/kele-serverlink/issues',
    wiki_url: null,
    // 保持提交审核状态
    requested_status: 'approved',
  }, 'links + resubmit');

  const r = await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } });
  const p = await r.json();
  console.log('status:', p.status, '| requested:', p.requested_status);
  console.log('source_url:', p.source_url);
  console.log('issues_url:', p.issues_url);
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
