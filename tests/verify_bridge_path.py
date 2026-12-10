# -*- coding: utf-8 -*-
"""验证插件在 MCDR 里算出的 BRIDGE 路径 = <root>/server/config/keleserverlink/。"""
import os
import shutil
import subprocess
import sys
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"C:\mcbridgetest"
if os.path.exists(BASE):
    shutil.rmtree(BASE)
os.makedirs(os.path.join(BASE, "plugins"), exist_ok=True)
shutil.copy(r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr",
            os.path.join(BASE, "plugins"))
open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(
    "language: zh_cn\nworking_directory: server\nadvanced_console: false\n"
    "disable_console_thread: true\n")
open(os.path.join(BASE, "permission.yml"), "w", encoding="utf-8").write("default: 1\n")

PY = sys.executable
log = open(os.path.join(BASE, "run.log"), "w", encoding="utf-8")
proc = subprocess.Popen([PY, "-m", "mcdreforged", "start", "--no-server-start"],
                        cwd=BASE, stdout=log, stderr=subprocess.STDOUT,
                        stdin=subprocess.DEVNULL)
time.sleep(12)
log.close()
proc.terminate()
try:
    proc.wait(timeout=5)
except Exception:
    proc.kill()

t = open(os.path.join(BASE, "run.log"), encoding="utf-8", errors="replace").read()
for line in t.splitlines():
    if any(k in line for k in ("kele_mod_updater", "KeleBridge", "ERROR", "已加载")):
        print(line[:200])

# 握手文件应该出现在 <root>/server/config/keleserverlink/
p = os.path.join(BASE, "server", "config", "keleserverlink", "mcdr_bridge.json")
print("handshake at server/config:", os.path.exists(p), p)
if os.path.exists(p):
    print("content:", open(p, encoding="utf-8").read()[:200])
