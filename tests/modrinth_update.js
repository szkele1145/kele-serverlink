/**
 * 更新 Modrinth 项目描述（双语）+ 短描述 + 版本 changelog。
 *
 * 审核中也能改（PROJECT_WRITE 权限足够）；改完仍保持 requested_status=approved，
 * 不需要重新提交 —— 若审核员已看过旧版，新内容会以最新为准。
 */
const fs = require('fs');
const { BODY, CHANGELOG, DESCRIPTION } = require('./modrinth_body.js');

const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const VID = 'gEdd0vVz';

async function patch(url, body, label) {
  const r = await fetch(url, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const t = await r.text();
  console.log(label, '->', r.status, t.slice(0, 200));
  return r.ok;
}

async function main() {
  await patch(`${API}/project/${PID}`, {
    description: DESCRIPTION,
    body: BODY,
    // 保持提交审核状态（PATCH 不传会保留，这里显式重申一次）
    requested_status: 'approved',
  }, 'project body+description');

  await patch(`${API}/version/${VID}`, {
    changelog: CHANGELOG,
  }, 'version changelog');

  // 复查
  const pr = await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } });
  if (pr.ok) {
    const p = await pr.json();
    console.log('project status:', p.status, '| requested:', p.requested_status);
    console.log('body length:', (p.body || '').length, '| has English:', (p.body || '').includes('3-step install'));
    console.log('has Chinese:', (p.body || '').includes('三步安装'));
  }
  const vr = await fetch(`${API}/version/${VID}`, { headers: { Authorization: TOKEN } });
  if (vr.ok) {
    const v = await vr.json();
    console.log('version status:', v.status, '| changelog has EN:', (v.changelog || '').includes('English'));
  }
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
