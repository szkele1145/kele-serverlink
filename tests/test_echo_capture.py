# -*- coding: utf-8 -*-
"""验证 on_info 捕获窗：多行 stdout 是否全部回传到桥接 replies。

直接 import 插件模块（用真实 mcdreforged 依赖），设置 BRIDGE/_capture，
构造 info 对象逐行喂给 on_info，断言 replies 收齐所有行。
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
with open(BRIDGE, "w", encoding="utf-8") as f:
    json.dump({"plugin_ready": True}, f)

# 加载模块
spec = importlib.util.spec_from_file_location("kele_mod_updater", PYFILE)
m = importlib.util.module_from_spec(spec)
sys.modules["kele_mod_updater"] = m
spec.loader.exec_module(m)
m.BRIDGE = BRIDGE

# 假 server（on_info 捕获分支只用到 logger，核心写文件用 _append_partial）
class Logger:
    def info(self, x): pass
    def warning(self, x): print("WARN", x)
class Server:
    logger = Logger()

server = Server()

class Info:
    def __init__(self, content, is_user=False):
        self.content = content
        self.is_user = is_user

# 开捕获窗（worker 就是这么开的）
token = "tok-echo"
m._capture.update(active=True, token=token, group="12345", lines=[], until=0)

# 注入：5 行有效 stdout + 3 行应被过滤的噪音
lines = [
    "[Server] [12:00:00] [Server thread/INFO]: 【槽位信息】",
    "[Server] [12:00:00] [Server thread/INFO]: 槽位 1: A群 (111)",
    "[Server] [12:00:00] [Server thread/INFO]: 槽位 2: B群 (222)",
    "[Server] [12:00:00] [Server thread/INFO]: 槽位 3: C群 (333)",
    "[Server] [12:00:00] [Server thread/INFO]: 共 3 个槽位",
]
noise = [
    "",  # 空行
    "[KeleBridge] 文件桥接已加载",  # 本插件日志
    "[Updater] 检查更新中",  # 本插件日志
]
for ln in lines + noise:
    m.on_info(server, Info(ln, is_user=False))

# is_user=True 的行（真实玩家聊天）不应捕获
m.on_info(server, Info("<Steve> 玩家发言", is_user=True))

# 关闭捕获窗
m._capture["active"] = False

# 读 replies
with open(BRIDGE, encoding="utf-8") as f:
    data = json.load(f)
replies = [r["text"] for r in data.get("replies", []) if r.get("token") == token]
print("注入有效行:", len(lines), "+ 噪音", len(noise) + 1)
print("回显行数:", len(replies))
for r in replies:
    print("  ->", r)

got = len(replies)
expected = ["【槽位信息】", "槽位 1: A群 (111)", "槽位 2: B群 (222)",
            "槽位 3: C群 (333)", "共 3 个槽位"]
ok = (got == len(lines)
      and all(any(e in r and "Server thread" not in r and "[Server]" not in r
                  for r in replies) for e in expected))
if ok:
    print("PASS: 全部有效行回传、日志前缀已剥、噪音已过滤")
else:
    print(f"FAIL: 期望 {len(lines)} 行干净回显，实际 {got} 行")
    sys.exit(1)
