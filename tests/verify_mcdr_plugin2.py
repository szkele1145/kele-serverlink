# -*- coding: utf-8 -*-
"""真 MCDR 加载插件验证，加载完自动退出。"""
import os
import sys
import shutil
import subprocess
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"C:\mcplugintest"
if os.path.exists(BASE):
    shutil.rmtree(BASE)
os.makedirs(os.path.join(BASE, "plugins"), exist_ok=True)
shutil.copy(r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr",
            os.path.join(BASE, "plugins"))
open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(
    "language: zh_cn\nadvanced_console: false\ndisable_console_thread: true\n")

PY = sys.executable
log = open(os.path.join(BASE, "verify2.log"), "w", encoding="utf-8")
proc = subprocess.Popen([PY, "-m", "mcdreforged", "start", "--auto-init", "--no-server-start"],
                        cwd=BASE, stdout=log, stderr=subprocess.STDOUT,
                        stdin=subprocess.DEVNULL)
time.sleep(15)
log.close()
proc.terminate()
try:
    proc.wait(timeout=5)
except Exception:
    proc.kill()

t = open(os.path.join(BASE, "verify2.log"), encoding="utf-8", errors="replace").read()
for line in t.splitlines():
    if any(k in line for k in ("kele_mod_updater", "ERROR", "KeleBridge", "已加载", "Fail")):
        print(line[:180])
