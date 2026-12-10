# -*- coding: utf-8 -*-
"""验证插件包能被 MCDR 2.16 正确加载（无服务器模式）。"""
import os
import sys
import shutil
import json
import subprocess
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"C:\mcplugintest"
if os.path.exists(BASE):
    shutil.rmtree(BASE)
os.makedirs(os.path.join(BASE, "plugins"), exist_ok=True)

# 复制插件
shutil.copy(r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr",
            os.path.join(BASE, "plugins"))

# 配置：不启动服务器
cfg = """language: zh_cn
advanced_console: false
disable_console_thread: true
"""
open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(cfg)
print("prepared", BASE)
