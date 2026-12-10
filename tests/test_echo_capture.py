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
m._capture["active"] = False

# ---- 检查插件写入的 replies：group 必须正确、4 行全在 ----
with open(BRIDGE, encoding="utf-8") as f:
    data = json.load(f)
replies = [r for r in data.get("replies", []) if r.get("token") == token]
print("插件写入行数:", len(replies))
for r in replies:
    print(f"  group={r.get('group')!r} text={r.get('text')[:40]}")

bad = [r for r in replies if r.get("group") != group]
if len(replies) != 4 or bad:
    print(f"FAIL: 期望 4 行且 group 全为 {group!r}，实际 {len(replies)} 行，错 group {len(bad)}")
    sys.exit(1)
print("PASS-1: 4 行全部写入且 group 正确（不再延迟回填）")

# ---- 模拟 mod 侧轮询：只移除已发送行，不清空数组 ----
def mod_poll():
    with open(BRIDGE, encoding="utf-8") as f:
        d = json.load(f)
    arr = d.get("replies", [])
    if not arr:
        return []
    sent = []
    handled = []
    for el in arr:
        gid = el.get("group", "")
        text = el.get("text", "")
        if not gid or not text:
            continue
        sent.append(text)
        handled.append(el)
    if handled:
        # 复刻 mod 的 removeAll（按对象相等）
        for h in handled:
            if h in arr:
                arr.remove(h)
        with open(BRIDGE, "w", encoding="utf-8") as f:
            json.dump(d, f, ensure_ascii=False)
    return sent

sent1 = mod_poll()
print("mod 第一次轮询发出:", len(sent1), "行")
with open(BRIDGE, encoding="utf-8") as f:
    left = json.load(f).get("replies", [])
print("残留未发送行:", len(left))

if len(sent1) == 4 and len(left) == 0:
    print("PASS-2: 4 行全部发出，无残留无重复")
else:
    print(f"FAIL: 发出 {len(sent1)} 行，残留 {len(left)} 行")
    sys.exit(1)
print("ALL PASS")
