# -*- coding: utf-8 -*-
"""创建 GitHub Release 并上传 jar（标准库实现，避免 PowerShell 编码/引号问题）。"""
import io
import json
import sys
import urllib.request

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

TOKEN = io.open(r"F:\vibe coding工程\sfx\.ghtoken", encoding="utf-8").read().strip()
OWNER = "szkele1145"
REPO = "kele-serverlink"
TAG = "v1.0.0"
JAR = r"F:\vibe coding工程\gugubot-qq-ws\keleserverlink-1.21.1-neoforge-1.0.0.jar"

BODY = """QQ ⇄ Minecraft 双向聊天互通，一个 NeoForge mod 搞定。

不用装 MCDR、不用开 RCON、不占端口。放到 mods/ 里改一行配置就能用。

## 三步安装

1. 把 jar 放进服务端 `mods/`
2. 启动一次服务器 → 生成 `config/keleserverlink/`（config.yml + keleserverlink.log）
3. 改配置里那一处：
   - **OneBot（推荐）**：`type: onebot` + 填 host/port/token
   - **QQ 官方**：`type: ws` + 填 appid/secret

然后群里发 `#帮助` 验证。

## 功能

- 双向聊天（QQ→MC 走系统消息包，离线服不报聊天验证错误）
- 绑定 / 解绑 / 白名单（调用原版 /whitelist）
- 免 RCON：#玩家列表、#TPS、#执行、#状态
- 投票（群里发「关服」发起，同意/反对表决）
- 违禁词 / 关键词 / 待办 / 活跃白名单 / 排行榜
- 播报：进出（可配冷却）、成就、死亡、开关机
- 定时广播、卡顿告警、撤回提示、未绑定检查、配置检验、启动指令、检查更新
- `#klsl` 项目信息与免责声明

## 说明

- 要求 NeoForge 1.21.1（21.1.x）、Java 21
- **仅服务端**需要安装，客户端不用装
- 客户端装 ChatImage 之类可解析 CICode 的 mod 后，`chat_image: true` 能在游戏里看 QQ 图片
- 日志在 `config/keleserverlink/keleserverlink.log`（与配置同目录，排障直接打包这个目录）

## 链接

- 仓库：https://github.com/szkele1145/kele-serverlink
- 反馈群：1129543042

完整说明见 README。
"""


def api(path, method="GET", data=None, content_type="application/json"):
    url = "https://api.github.com" + path
    headers = {
        "Authorization": "token " + TOKEN,
        "User-Agent": "kele-serverlink",
        "Accept": "application/vnd.github+json",
    }
    body = None
    if data is not None:
        if content_type == "application/json":
            body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        else:
            body = data
        headers["Content-Type"] = content_type
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=120) as resp:
        raw = resp.read()
        return resp.status, (json.loads(raw) if raw else None)


# 1) 删掉同 tag 的旧 release（可重入）
try:
    st, rel = api(f"/repos/{OWNER}/{REPO}/releases/tags/{TAG}")
    if st == 200 and rel:
        api(f"/repos/{OWNER}/{REPO}/releases/{rel['id']}", "DELETE")
        print("deleted existing release", rel["id"])
except Exception as e:
    print("no existing release:", e.__class__.__name__)

# 2) 创建 release
st, rel = api(f"/repos/{OWNER}/{REPO}/releases", "POST", {
    "tag_name": TAG,
    "name": "v1.0.0 — 首个版本",
    "body": BODY,
    "draft": False,
    "prerelease": False,
})
print("create release:", st, rel.get("html_url"))
if st != 201:
    print("FAILED:", rel)
    raise SystemExit(1)

# 3) 上传 jar
upload_url = rel["upload_url"].split("{")[0]
jar_bytes = io.open(JAR, "rb").read()
name = JAR.split("\\")[-1]
st2, asset = api(upload_url + "?name=" + urllib.parse.quote(name), "POST",
                 jar_bytes, "application/java-archive")
print("upload jar:", st2, asset.get("browser_download_url") if asset else "")
