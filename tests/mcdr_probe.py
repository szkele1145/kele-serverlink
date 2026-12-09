# -*- coding: utf-8 -*-
"""实测：MCDR 收到伪造的 <KeleBot> !!cmd 行，会不会执行命令。"""
import sys
import subprocess
import time
import os
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

TEST_DIR = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
os.makedirs(TEST_DIR, exist_ok=True)

# 写一个测试插件：收到任意命令就记录到文件
plugin = '''import os
from mcdreforged.api.all import *

MARK = os.path.join(os.path.dirname(__file__), "hit.txt")

def on_load(server, prev):
    server.register_command(
        Literal("!!hhh").runs(lambda src: open(MARK, "a", encoding="utf-8").write("HIT: " + str(src) + "\\n"))
    )
    server.logger.info("test plugin loaded")

def on_info(server, info):
    with open(os.path.join(os.path.dirname(__file__), "info.txt"), "a", encoding="utf-8") as f:
        f.write(repr((info.content, info.player, info.is_player, info.source)) + "\\n")
'''
os.makedirs(os.path.join(TEST_DIR, "plugins"), exist_ok=True)
with open(os.path.join(TEST_DIR, "plugins", "test_plugin.py"), "w", encoding="utf-8") as f:
    f.write(plugin)

print("prepared test plugin")
print("dir:", TEST_DIR)
