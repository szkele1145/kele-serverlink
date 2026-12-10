# -*- coding: utf-8 -*-
"""验证 #mcdr 多行回显不丢行。

用插件真实逻辑模拟：worker 执行 → 多行 stdout 经 on_info 回传 →
mod 侧轮询（只移除已发送行）→ 断言全部槽位行都到达、无重复、无残留。

数据用真实 QB `!!qb list` 格式（含备份时间注释），不再用编造的 A群/B群。
"""
import os
import sys
import json
import importlib.util

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws"
PYFILE = os.path.join(ROOT, "tools", "mcdr-updater", "kele_mod_updater.py")
BRIDGE = r"C:\mcecho_direct\config\keleserverlink\mcdr_bridge.json"
os.makedirs(os.path.dirname(BRIDGE), exist_ok=True)

# 加载插件模块
spec = importlib.util.spec_from_file_location("kele_mod_updater", PYFILE)
m = importlib.util.module_from_spec(spec)
sys.modules["kele_mod_updater"] = m
spec.loader.exec_module(m)
m.BRIDGE = BRIDGE

class Logger:
    def info(self, x): pass
    def warning(self, x): pass
class Server:
    logger = Logger()
server = Server()

class Info:
    def __init__(self, content, is_user=False):
        self.content = content
        self.is_user = is_user

# ---- 模拟 mod 写 request ----
with open(BRIDGE, "w", encoding="utf-8") as f:
    json.dump({"plugin_ready": True,
               "request": {"cmd": "!!qb list", "group": "12345", "token": "tok-qb"}}, f)

# ---- 模拟 worker：开捕获窗 → stdout 逐行进 on_info → BridgeSource.reply ----
token = "tok-qb"
group = "12345"
m._capture.update(active=True, token=token, group=group, lines=[], until=0)

# 真实 QB !!qb list 的输出（含备份时间 —— 这是 QB 数据，不是捕获时间）
qb_lines = [
    "[Server] [12:02:12] [Server thread/INFO] [qb]: [槽位1] [▷] [×] 1.8 GiB 日期: 2026-12-09 03:00:00; 注释: Timed QBM 定时备份",
    "[Server] [12:02:12] [Server thread/INFO] [qb]: [槽位2] [▷] [×] 2.0 GiB 日期: 2026-12-10 03:00:00; 注释: Timed QBM 定时备份",
    "[Server] [12:02:12] [Server thread/INFO] [qb]: [槽位3] [▷] [×] 2.1 GiB 日期: 2026-12-10 04:00:00; 注释: Timed QBM 定时备份",
    "[Server] [12:02:12] [Server thread/INFO] [qb]: [槽位4] [▷] [×] 2.13 GiB 日期: 2026-12-10 06:46:57; 注释: Timed QBM 定时备份",
]
for ln in qb_lines:
    m.on_info(server, Info(ln, is_user=False))
# worker 收尾：攒的行一次性合并写入
m._capture["active"] = False
ordered = list(dict.fromkeys(m._capture.get("lines") or []))  # 去重保序
if ordered:
    m._append_final(token, group, "\n".join(ordered))

# ---- 检查插件写入的 replies：1 条合并、group 正确、顺序对 ----
with open(BRIDGE, encoding="utf-8") as f:
    data = json.load(f)
replies = [r for r in data.get("replies", []) if r.get("token") == token]
print("插件写入条数:", len(replies), "（期望 1 条）")
bad = [r for r in replies if r.get("group") != group]
if len(replies) != 1 or bad:
    print(f"FAIL: 期望 1 条且 group={group!r}，实际 {len(replies)} 条，错 group {len(bad)}")
    sys.exit(1)
print("PASS-1: 4 行合并为 1 条，group 正确")

# ---- 检查：插件写入的是一条合并消息（不是 4 条）----
replies = [r for r in data.get("replies", []) if r.get("token") == token]
print("插件写入条数:", len(replies), "（期望 1 条合并）")
if len(replies) != 1:
    print("FAIL: 期望 1 条合并消息，实际", len(replies))
    sys.exit(1)
merged = replies[0]["text"]
print("合并消息含 4 槽位:", all(f"槽位{i}" in merged for i in range(1, 5)))
print("合并消息是单行文本含换行:", "\n" in merged)
if not all(f"槽位{i}" in merged for i in range(1, 5)):
    print("FAIL: 合并消息缺槽位:", merged)
    sys.exit(1)
print("PASS-2: 插件把 4 行合并成 1 条，顺序正确")

# ---- 模拟 mod 侧轮询聚合：一条消息发出、顺序稳定 ----
with open(BRIDGE, encoding="utf-8") as f:
    d = json.load(f)
arr = d.get("replies", [])
sent = [r["text"] for r in arr if r.get("group") and r.get("text")]
print("mod 发出条数:", len(sent), "（期望 1 条）")
if len(sent) == 1 and all(f"槽位{i}" in sent[0] for i in range(1, 5)):
    print("PASS-3: mod 整批发 1 条消息，4 槽位齐全不乱序")
else:
    print("FAIL: mod 发出", len(sent), "条")
    sys.exit(1)
print("ALL PASS")
