const fs = require('fs');
const TOKEN = fs.readFileSync('F:/vibe coding工程/sfx/.mrtoken', 'utf8').trim();
const API = 'https://api.modrinth.com/v2';
const PID = 'fhBFPXUb';

const ATTR_EN = `
## Credits

This mod's design and approach were inspired by the **GUGUBot** MCDReforged
plugin — a long-standing QQ-to-Minecraft chat bridge on MC servers. Special
thanks to the GUGUBot project and its author for the original idea and for the
community that grew around it.
`;

const ATTR_ZH = `
## 致谢

本模组的产品思路与功能设计参考了 MCDReforged 插件 **GUGUBot** —— 一个在 MC
服务器上长期运行的 QQ 与 Minecraft 聊天互通方案。特别感谢 GUGUBot 项目及其作者
提出的原始思路，以及围绕它形成的社区。
`;

async function main() {
  const p = await (await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } })).json();
  let body = p.body;
  if (body.includes('GUGUBot')) {
    console.log('already has GUGUBot attribution, skip');
    return;
  }
  // 英文段插到英文链接段之前（--- 分隔线前），中文段插到中文末尾
  const sep = '\n---\n\n# kele\'s ServerLink（中文）';
  if (body.includes(sep)) {
    body = body.replace(sep, '\n' + ATTR_EN + sep);
  } else {
    body = body + '\n' + ATTR_EN;
  }
  // 中文致谢加在文件位置段之前
  const anchor = '\n## 反馈\n';
  if (body.includes(anchor)) {
    body = body.replace(anchor, '\n' + ATTR_ZH + anchor);
  } else {
    body = body + '\n' + ATTR_ZH;
  }

  const r = await fetch(`${API}/project/${PID}`, {
    method: 'PATCH',
    headers: { Authorization: TOKEN, 'Content-Type': 'application/json' },
    body: JSON.stringify({ body }),
  });
  const t = await r.text();
  console.log('patch body:', r.status, r.ok ? 'OK' : t.slice(0, 300));
  if (r.ok) {
    const v = await (await fetch(`${API}/project/${PID}`, { headers: { Authorization: TOKEN } })).json();
    console.log('has GUGUBot:', v.body.includes('GUGUBot'));
    console.log('--- 致谢段 ---');
    const i = v.body.indexOf('## Credits');
    console.log(v.body.slice(i, i + 420));
  }
}
main().catch(e => { console.error('FATAL', e); process.exit(1); });
