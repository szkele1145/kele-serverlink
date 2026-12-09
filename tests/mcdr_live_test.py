# -*- coding: utf-8 -*-
"""起一个真 MCDR（无服务器模式），把伪造的 stdout 行喂进去，看命令是否执行。"""
import os
import sys
import time
import subprocess
import io

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"

# 配置：no_server 模式（MCDR 支持 --no-server 直接收 stdin）
cfg = """language: zh_cn
advanced_console: false
disable_console_thread: false
"""
io.open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(cfg)

# 插件：注册 !!hhh 命令，执行时写文件
plugin = r'''import os
from mcdreforged.api.all import *
MARK = os.path.join(os.path.dirname(__file__), "hit.txt")
def on_load(server, prev):
    @new_thread("test")
    def _():
        server.register_command(Literal("!!hhh").runs(lambda src: open(MARK, "a").write("HIT by " + type(src).__name__ + "\n")))
    server.logger.info("TESTPLUGIN LOADED")
def on_info(server, info):
    with open(os.path.join(os.path.dirname(__file__), "info.txt"), "a", encoding="utf-8") as f:
        f.write(f"content={info.content!r} player={info.player!r} is_player={info.is_player} src={info.source}\n")
'''
io.open(os.path.join(BASE, "plugins", "test_plugin.py"), "w", encoding="utf-8").write(plugin)

print("ready")
