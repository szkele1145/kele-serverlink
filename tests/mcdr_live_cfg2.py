# -*- coding: utf-8 -*-
import os, sys, io
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
PY = sys.executable.replace("\\", "/")
SERVER = os.path.join(BASE, "fake_server.py").replace("\\", "/")
cfg = f"""language: zh_cn
start_command: '\"{PY}\" \"{SERVER}\"'
handler: vanilla
advanced_console: false
"""
io.open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8", newline="\n").write(cfg)
print(cfg)
