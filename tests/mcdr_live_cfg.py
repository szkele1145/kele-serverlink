# -*- coding: utf-8 -*-
"""启动 MCDR（加载测试插件，连假服务器）。"""
import os
import sys
import io

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"

# 清标记
for f in ("hit.txt", "info.txt", "trigger.txt"):
    p = os.path.join(BASE, f)
    if os.path.exists(p):
        os.remove(p)

PY = sys.executable
cfg = f"""# MCDR test
language: zh_cn
start_command: "{PY}" "{os.path.join(BASE, 'fake_server.py')}"
handler: vanilla
advanced_console: false
"""
io.open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(cfg)
print("config written")
print("python:", PY)
