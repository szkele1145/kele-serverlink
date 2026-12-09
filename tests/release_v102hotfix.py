# -*- coding: utf-8 -*-
"""发布 v1.0.2hotfix（GitHub）。"""
import io
import json
import sys
import urllib.parse
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER, REPO = "szkele1145", "kele-serverlink"
TAG = "v1.0.2hotfix"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.2hotfix.jar"
NAME = JAR.split("\\")[-1]

BODY = """**v1.0.2-hotfix — MCDR / #执行 结果回传 QQ 群**

**English**
- `#mcdr` results now come back to the QQ group. Previously the MCDR plugin executed the
  command (updater logs showed it downloaded & installed) but `src.reply()` answered the fake
  `<KeleBot>` console player — the group saw nothing and it looked like the command did nothing.
- New channel: mod writes a `pending` request (group + command) into
  `config/keleserverlink/mcdr_reply.json`; the MCDR plugin appends execution results to
  `replies` in the same file; the mod polls it every second, sends results to the group
  and clears them.
- The bundled updater plugin (`kele_mod_updater.mcdr`) is updated to use this channel:
  `!!klsl check/update` now report "checking…", "found new version…", "installed …,
  restart to apply" and failures back into the group.
- `#执行` already echoed output; verified working (`Command output: There are 0 of a
  max of 5 players online`).

**中文**
- `#mcdr` 的执行结果现在会**回传到 QQ 群**。之前命令其实执行成功了
  （updater 日志显示下载安装完成），但 `src.reply()` 回复给伪造的
  `<KeleBot>` 控制台玩家 —— 群里什么都看不到，看起来像没生效。
- 新通道：mod 把待执行请求（群号+命令）写进
  `config/keleserverlink/mcdr_reply.json` 的 `pending`；MCDR 插件把执行结果
  追加进同一文件的 `replies`；mod 每秒轮询、发到发起群、然后清空。
- 打包的更新插件（`kele_mod_updater.mcdr`）已同步更新：`!!klsl check/update`
  会把「开始下载…」「发现新版本…」「已安装…重启生效」「失败原因」发回群里。
- `#执行` 本就有回显，已验证（`Command output: There are 0 of a max of 5 players online`）。

**需要一起更新**
- 把新版 `kele_mod_updater.mcdr` 放进 MCDR 的 plugins 目录（旧版没有回传逻辑，
  只更新 mod 的话 `#mcdr` 仍看不到结果）。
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
        "name": "v1.0.2-hotfix — #mcdr 结果回传 QQ 群",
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

# 上传 mcdr 插件包
mcdr = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr"
mcdr_name = "kele_mod_updater.mcdr"
s3, a2 = req(up + "?name=" + urllib.parse.quote(mcdr_name), "POST",
             io.open(mcdr, "rb").read(), "application/octet-stream")
print("upload plugin:", s3, "| size:", (a2 or {}).get("size"))

st, rs = req(f"https://api.github.com/repos/{OWNER}/{REPO}/releases?per_page=100")
print("\nreleases:", [(r.get("tag_name"), [a["name"] for a in r.get("assets", [])])
                       for r in (rs or [])])
