# -*- coding: utf-8 -*-
"""把测试文件放到无中文无空格路径，避免 MCDR 启动问题。"""
import os
import shutil
import io
import sys

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
SRC = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
DST = r"C:\mcdrtest"
if os.path.exists(DST):
    shutil.rmtree(DST)
os.makedirs(os.path.join(DST, "plugins"), exist_ok=True)

shutil.copy(os.path.join(SRC, "fake_server.py"), os.path.join(DST, "fake_server.py"))
shutil.copy(os.path.join(SRC, "plugins", "test_plugin.py"),
            os.path.join(DST, "plugins", "test_plugin.py"))

# 修插件里的路径
p = os.path.join(DST, "plugins", "test_plugin.py")
t = io.open(p, encoding="utf-8").read().replace(
    r'F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live', DST)
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
# 修假服务器里的路径
p2 = os.path.join(DST, "fake_server.py")
t2 = io.open(p2, encoding="utf-8").read().replace(
    r'F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live', DST)
io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)

PY = sys.executable.replace("\\", "/")
cfg = f"""language: zh_cn
start_command: '{PY} {DST}/fake_server.py'
advanced_console: false
"""
io.open(os.path.join(DST, "config.yml"), "w", encoding="utf-8", newline="\n").write(cfg)
print("ready at", DST)
print(cfg)
