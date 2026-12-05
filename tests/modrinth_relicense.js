const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const REPO = 'F:/vibe coding工程/gugubot-qq-ws';
const JAR = REPO + '/keleserverlink-1.21.1-neoforge-1.0.0.jar';
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';
const jar = fs.readFileSync(JAR);
const jarName = JAR.split('/').pop();
const { CHANGELOG } = require('./modrinth_body.js');

const LICENSE_CHANGELOG = `**v1.0.1 — 许可证变更 / License change**

**English**
- License changed from MIT to **CC BY-NC-ND 4.0** (Attribution-NonCommercial-NoDerivatives 4.0)
- Source remains publicly viewable, but redistribution of modified versions and
  commercial use are not permitted; unmodified sharing (modpacks, server packs) is allowed
- No functional changes in this version

**中文**
- 许可证由 MIT 变更为 **CC BY-NC-ND 4.0**（署名 - 非商业性使用 - 禁止演绎 4.0）
- 源码仍公开可查看，但**禁止二次创作/修改后再发布**，**禁止商用**；原样分享（整合包、服务器包）允许
- 本版本无功能改动

---
` + CHANGELOG;

async function api(path, method = 'GET', body = null) {
  const headers = { Authorization: TOKEN };
  let payload;
  if (body !== null) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const r = await fetch(API + path, { method, headers, body: payload });
  const t = await r.text();
  return { status: r.status, body: t ? JSON.parse(t) : null };
}

async function main() {
  // 1) 项目许可证 -> CC-BY-NC-ND-4.0
  const p = await api(`/project/${PID}`, 'PATCH', {
    license_id: 'CC-BY-NC-ND-4.0',
  });
  console.log('license patch:', p.status);

  // 2) 删掉旧的 1.0.0 版本（避免两版并存造成混淆）
  const vs = await api(`/project/${PID}/version`);
  for (const v of vs.body || []) {
    if (v.version_number === '1.0.0') {
      const d = await api(`/version/${v.id}`, 'DELETE');
      console.log('deleted version 1.0.0:', d.status, v.id);
    }
  }

  // 3) 上传 1.0.1
  const data = {
    project_id: PID,
    name: 'v1.0.1',
    version_number: '1.0.1',
    changelog: LICENSE_CHANGELOG,
    game_versions: ['1.21.1'],
    loaders: ['neoforge'],
    version_type: 'release',
    featured: false,
    status: 'listed',
    environment: 'server_only',
    file_parts: ['file0'],
    primary_file: 'file0',
    dependencies: [],
  };
  const fd = new FormData();
  fd.set('data', new Blob([JSON.stringify(data)], { type: 'application/json' }), 'data');
  fd.set('file0', new Blob([jar], { type: 'application/java-archive' }), jarName);
  const r = await fetch(API + '/version', {
    method: 'POST',
    headers: { Authorization: TOKEN },
    body: fd,
  });
  const txt = await r.text();
  console.log('version 1.0.1:', r.status, txt.slice(0, 200));
  if (r.ok) {
    const v = JSON.parse(txt);
    console.log('VERSION OK:', 'https://modrinth.com/mod/keleserverlink/version/' + v.id);
    console.log('version id for release note:', v.id);
  }

  // 4) 重新提交审核（许可证变更后需重新排队）
  const s = await api(`/project/${PID}`, 'PATCH', { requested_status: 'approved' });
  console.log('resubmit:', s.status);

  // 5) 复查
  const chk = await api(`/project/${PID}`);
  console.log('project status:', chk.body.status, '| requested:', chk.body.requested_status,
              '| license:', chk.body.license_id || chk.body.license);
}

main().catch((e) => { console.error('FATAL', e); process.exit(1); });
