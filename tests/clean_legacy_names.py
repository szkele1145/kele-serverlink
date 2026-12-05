# -*- coding: utf-8 -*-
"""清理 mod 源码里 gugubot / gensokyo 的遗留痕迹。

用户要求：这是自己做的模组，不该留旧项目的命名。
- 配置段名 GUGUBot/KUGUBot → Kele
- 注释里的 gensokyo / Gensokyo 案例 → 中性表述（NapCat / Lagrange 等）
"""
import io
import glob
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\guguchat-mod\src\main\java\com\kele\serverlink"

# (文件, 原文, 替换文本)
RULES = [
    # CommandSystem javadoc
    ("command/CommandSystem.java",
     "{@code GUGUBot.command_prefix}", "{@code Kele.command_prefix}"),
    # 主类：onebot 后端示例去掉 gensokyo
    ("KeleServerLinkMod.java",
     " *   <li><b>onebot</b>：连 OneBot v11 实现（gensokyo / NapCat / Lagrange…）。",
     " *   <li><b>onebot</b>：连任意 OneBot v11 实现（NapCat / Lagrange / 各类 OneBot 服务端）。"),
    # QQGateway 门面
    ("qq/QQGateway.java",
     " *   <li>{@link OneBotGateway}：OneBot v11（gensokyo / NapCat / Lagrange…）</li>",
     " *   <li>{@link OneBotGateway}：OneBot v11（NapCat / Lagrange 等实现）</li>"),
    # OneBotClient 类注释
    ("onebot/OneBotClient.java",
     " * {@link java.net.http.WebSocket} 客户端连到 OneBot 实现（gensokyo /\n * NapCat / Lagrange 等）的 WS 服务端。",
     " * {@link java.net.http.WebSocket} 客户端连到 OneBot v11 实现（NapCat /\n * Lagrange 等）的 WS 服务端。"),
    # OneBotClient token 注释
    ("onebot/OneBotClient.java",
     "        // （gensokyo ws_server_token / NapCat token）会直接拒绝连接",
     "        // （NapCat token / 各类 OneBot 服务端的 token）会直接拒绝连接"),
    # QQReplyPool 标题
    ("ws/QQReplyPool.java",
     " * Gensokyo 式 msg_id 回复池 —— 绕开官方主动消息限额。",
     " * 被动回复池（msg_id + msg_seq）—— 绕开官方主动消息限额。"),
]

changed = 0
for rel, old, new in RULES:
    path = f"{ROOT}/{rel}".replace("/", "\\")
    try:
        t = io.open(path, encoding="utf-8").read()
    except FileNotFoundError:
        print("MISSING:", path)
        continue
    if old in t:
        t = t.replace(old, new)
        io.open(path, "w", encoding="utf-8", newline="\n").write(t)
        changed += 1
        print("OK:", rel)
    else:
        print("skip(not found):", rel, "|", old[:50])

# 兜底扫描：确认再无 gugubot / gensokyo
print("\n=== 残留扫描 ===")
import re
for f in glob.glob(f"{ROOT}/**/*.java", recursive=True):
    t = io.open(f, encoding="utf-8", errors="replace").read()
    for m in re.finditer(r"(?i)gugubot|gensokyo|gsk", t):
        line = t[:m.start()].count("\n") + 1
        seg = t.splitlines()[line - 1].strip()[:100]
        print(f"  {f.split(chr(92))[-1]}:{line}: {seg}")
print(f"\n替换文件数: {changed}")
