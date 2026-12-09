# -*- coding: utf-8 -*-
"""假 MC 服务器：启动后按指令文件往 stdout 打印行（模拟 mod 的伪造输出）。"""
import sys
import time
import os

sys.stdout.reconfigure(encoding="utf-8", errors="replace", line_buffering=True)

BASE = r"F:\vibe coding工程\gugubot-qq-ws\tests\mcdr_live"
TRIG = os.path.join(BASE, "trigger.txt")

print("Fake server started", flush=True)
last = ""
while True:
    try:
        if os.path.exists(TRIG):
            with open(TRIG, encoding="utf-8") as f:
                content = f.read()
            os.remove(TRIG)
            if content and content != last:
                last = content
                for line in content.splitlines():
                    print(line, flush=True)
    except Exception:
        pass
    time.sleep(0.2)
