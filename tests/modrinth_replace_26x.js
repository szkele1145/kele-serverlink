const fs = require('fs');
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const BASE = 'F:/vibe coding工程/gugubot-qq-ws/';
const MAP = [
  { vid: '7EFUb0lg', name: 'keleserverlink-26.2-fabric-1.0.3.jar', path: BASE + 'fabric-26.2/build/libs/keleserverlink-fabric-26.2-1.0.3.jar' },
  { vid: 'phSZDIBB', name: 'keleserverlink-26.3-fabric-1.0.3.jar', path: BASE + 'fabric-26.3/build/libs/keleserverlink-fabric-26.3-1.0.3.jar' },
  { vid: 'gwll0hay', name: 'keleserverlink-26.4-fabric-1.0.3.jar', path: BASE + 'fabric-26.4/build/libs/keleserverlink-fabric-26.4-1.0.3.jar' },
];
// node 的 FormData/Blob 走 fetch 会被 Modrinth 拒（data 部件顺序问题），
// 改用系统 curl.exe：-F 按参数顺序生成 multipart，data 在前。
function curlUpload(vid, filePath, name) {
  const dataFile = require('os').tmpdir() + '/mrdata_' + vid + '.json';
  fs.writeFileSync(dataFile, JSON.stringify({ file_parts: ['file0'], primary_file: 'file0' }));
  const args = ['-sS', '-X', 'POST', `${API}/version/${vid}/file`,
    '-H', 'Authorization: ' + TOKEN,
    '-F', 'data=<' + dataFile + ';type=application/json',
    '-F', 'file0=@' + filePath + ';type=application/java-archive'];
  return execFileSync('curl.exe', args, { encoding: 'utf8' });
}
async function apiJson(path, method = 'GET', body) {
  const r = await fetch(API + path, { method, headers: { Authorization: TOKEN, ...(body ? { 'Content-Type': 'application/json' } : {}) }, body });
  return { status: r.status, json: r.status === 204 ? null : await r.json().catch(() => null) };
}
async function main() {
  for (const s of MAP) {
    const cur = (await apiJson(`/version/${s.vid}`)).json;
    const old = cur.files.find(f => f.primary) || cur.files[0];
    const localSha1 = crypto.createHash('sha1').update(fs.readFileSync(s.path)).digest('hex');
    console.log(s.vid, 'old:', old.hashes.sha1.slice(0, 8), 'new:', localSha1.slice(0, 8));
    // 1) 上传新文件（curl）
    const out = curlUpload(s.vid, s.path, s.name);
    if (out.trim()) console.log(s.vid, 'curl:', out.slice(0, 200));
    // 2) PATCH primary
    const p = await apiJson(`/version/${s.vid}`, 'PATCH', JSON.stringify({ primary_file: ['sha1', localSha1] }));
    console.log(s.vid, 'patch primary:', p.status);
    // 3) 删旧
    const d = await fetch(`${API}/version_file/${old.hashes.sha1}?algorithm=sha1&version_id=${s.vid}`,
      { method: 'DELETE', headers: { Authorization: TOKEN } });
    console.log(s.vid, 'delete old:', d.status);
    // 4) 验证
    const fin = (await apiJson(`/version/${s.vid}`)).json;
    const ok = fin.files.length === 1 && fin.files[0].hashes.sha1 === localSha1 && fin.files[0].primary;
    console.log(s.vid, ok ? 'VERIFIED single new primary' : 'CHECK: ' + fin.files.map(f => f.hashes.sha1.slice(0, 8) + '/p=' + f.primary).join(','));
  }
}
main().catch(e => { console.error('FATAL', e); process.exit(1); });
