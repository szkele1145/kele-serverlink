# -*- coding: utf-8 -*-
"""发布 v1.0.2（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2 — 配置差异更新（换模组无感切换）**

**English**
- Mod updates now migrate your `config.yml` automatically: the **new** template provides the
  skeleton (comments, options and their order all refreshed to this version) while **your values
  are carried over** unchanged.
- A `config.yml.template.md5` cache records the template's fingerprint. If the template did not
  change, nothing is touched — your file is never rewritten needlessly.
- Before rewriting, your old file is backed up to `config.yml.bak`.
- Keys that only existed in the old version are dropped; new keys appear with their defaults.

**中文**
- 模组更新后**自动迁移配置文件**：骨架用**新版本**模板（注释、选项、顺序都更新到新版），
  **值用你原来的** —— 换模组后配置值一个不丢，说明注释自动跟上新版本。
- 用 `config.yml.template.md5` 记录模板指纹：模板没变就**完全不动**你的文件（不会反复改写）。
- 改写前先备份成 `config.yml.bak`。
- 旧版本独有的键会被丢弃；新版本新增的键带默认值出现。

**迁移规则**
| 情况 | 处理 |
|---|---|
| 模板没变（MD5 相同） | 完全跳过，不动文件 |
| 用户改过的值 | 原样保留 |
| 新版新增的键 | 用默认值补上 |
| 旧版独有的键 | 丢弃 |
| 旧配置格式解析失败 | 跳过迁移，**原文件不动**，只记日志 |

**同版本包含**
- 卡顿告警默认开启 + 双阈值判定（TPS < 17 或平均 tick > 100ms，持续 2 秒）+ `#状态` 诊断
- WS `op:7` 后永久卡死修复（重连循环拿不回控制权）
- 图片/表情在游戏内是可点击按钮（点击开浏览器）
- 官方表情包 XML 替换为 `[表情包]`
- 非原版成就播报带 mod 标识
- 在线时长每 60 秒落盘 + 关服兜底
"""


def req(url, method="GET", data=None, ctype="application/json"):
    h = {"Authorization": "token " + TOKEN, "User-Agent": "kele-serverlink",
         "Accept": "application/vnd.github+json"}
    body = None
    if data is not None:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8") if ctype == "application/json" else data
        h["Content-Type"] = ctype
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    with urllib.request.urlopen(r, timeout=300) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


exists = False
try:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    exists = st == 200
except Exception:
    exists = False

if exists:
    print("exists, reusing", rel.get("html_url"))
else:
    st, rel = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases", "POST", {
        "tag_name": TAG,
        "name": "v1.0.2 — 配置差异更新（换模组无感切换）",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")

for a in rel.get("assets", []):
    req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
    print("deleted old asset", a["name"])

jar = io.open(JAR, "rb").read()
up = rel["upload_url"].split("{")[0]
s2, asset = req(up + "?name=" + urllib.parse.quote(NAME), "POST", jar,
                "application/java-archive")
print("upload:", s2, "| size:", (asset or {}).get("size"))
print("download:", (asset or {}).get("browser_download_url"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nreleases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                       for r in (rs or [])])
