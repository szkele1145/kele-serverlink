# -*- coding: utf-8 -*-
"""真实 MCDR 测试：起 MCDR，模拟服务器 stdout 输出 <Name> !!cmd，看命令是否执行。"""
import os
import sys
import subprocess
import time
import io

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
CFG = os.path.join(BASE, "config.yml")
HIT = os.path.join(BASE, "hit.txt")
INFO = os.path.join(BASE, "info.txt")
for f in (HIT, INFO):
    if os.path.exists(f):
        os.remove(f)

# 最小 MCDR 配置（不启真实服务器，用 !no_server 或直接测 handler）
cfg = """# MCDR 测试配置
language: zh_cn
start_command: ping -n 100000 127.0.0.1 >nul
"""
io.open(CFG, "w", encoding="utf-8").write(cfg)
print("prepared")
