# -*- coding: utf-8 -*-
"""发布 v1.0.3 + 删除 v1.0.2hotfix1-6（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.3"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.3.jar"
PLUGIN = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr"

BODY = """**v1.0.3 — 稳定版（合并 hotfix1-6 全部修复）**

**English**
This release merges all fixes from v1.0.2-hotfix1 through hotfix6. The hotfix releases have been removed.

Highlights:
- `#mcdr` now uses a **file bridge** (no ports): mod writes a request, the bundled MCDR plugin
  executes it with a console command source (works with **no players online**, e.g. remote rollback),
  and writes the result back for the mod to forward to QQ.
- If the bridge plugin is missing, the mod offers to **install its bundled plugin** into MCDR's
  `plugins/` (parent of the server dir) — use `#installplugin` (`#安装插件` in Chinese) with
  `#installplugin y` confirmation and clear restart instructions. `#mcdr` forwards any command.
- **Multilingual** (zh_cn / en_us): `#语言 en_us` per group, `/kele language en_us` globally,
  persisted in config.yml.
- Config **diff migration** on update: your values are preserved, new options added,
  old-only keys dropped (MD5 cache prevents re-applying).
- Online-time tracking flushed every 60s + on shutdown (no lost time on crash).
- Achievement broadcasts carry mod namespace; images/stickers in game are clickable;
  market-face XML cleaned; lag alert on by default with dual thresholds and `· 状态` diagnostics.
- WS reconnect fix (op:7 no longer hangs forever).

**中文**
本版本合并了 v1.0.2-hotfix1~6 的全部修复，hotfix 版本已删除。

要点：
- `#mcdr` 改用**文件桥接**（不占端口）：mod 写请求，内置 MCDR 插件用 console 身份执行
  （**无人在线也能回档**，比如异地操作），结果写回文件由 mod 转发到 QQ。
- 未装桥接插件时 mod 会询问是否**自动安装内置插件**到 MCDR 的 `plugins/`（服务器目录上一级），
  发 `#安装插件` 后再回复 `#安装插件 y` 确认，并有清楚的重启引导。
- **多语言**（zh_cn / en_us）：群内 `#语言 en_us`，游戏内 `/kele language en_us`，配置持久化。
- 更新时配置**差异迁移**：保留用户值、补新选项、删旧版独有键（MD5 缓存防重复）。
- 在线时长每 60 秒落盘 + 关服兜底（崩溃不丢时长）。
- 成就播报带 mod 标识；游戏内图片可点击；表情包 XML 已清理；卡顿告警默认开 + 双阈值 + 状态诊断。
- WS 断线重连修复（op:7 不再永久卡死）。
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


# 1) 删除 hotfix1-6
st, releases = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
DROP = {"v1.0.2hotfix", "v1.0.2hotfix2", "v1.0.2hotfix3",
        "v1.0.2hotfix4", "v1.0.2hotfix5", "v1.0.2hotfix6"}
for r in releases or []:
    if r.get("tag_name") in DROP:
        s, _ = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/{r['id']}", "DELETE")
        print("deleted release", r["tag_name"], "->", s)
        try:
            req(f"https://api.github.com/repos/{OWNER}/{REPO}/git/refs/tags/{r['tag_name']}", "DELETE")
            print("  deleted tag", r["tag_name"])
        except Exception as e:
            print("  tag delete failed:", e)

# 2) 创建 1.0.3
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
        "name": "v1.0.3 — 稳定版（合并 hotfix1-6）",
        "body": BODY, "draft": False, "prerelease": False,
    })
    print("create:", st, rel.get("html_url") if rel else "")

for a in rel.get("assets", []):
    req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", "DELETE")
    print("deleted old asset", a["name"])

up = rel["upload_url"].split("{")[0]
for path, ctype in ((JAR, "application/java-archive"),
                    (PLUGIN, "application/octet-stream")):
    name = path.split("\\")[-1]
    s, asset = req(up + "?name=" + urllib.parse.quote(name), "POST",
                   io.open(path, "rb").read(), ctype)
    print("upload", name, "->", s, "| size:", (asset or {}).get("size"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nreleases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                       for r in (rs or [])])
