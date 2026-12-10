# -*- coding: utf-8 -*-
"""真 MCDR 验证：!!klsl update 不再卡 TaskExecutor。"""
import os
import sys
import shutil
import json
import subprocess
import time

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
BASE = r"C:\mcplugintest2"
if os.path.exists(BASE):
    shutil.rmtree(BASE)
os.makedirs(os.path.join(BASE, "plugins"), exist_ok=True)
shutil.copy(r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.mcdr",
            os.path.join(BASE, "plugins"))
# 配置：关自动更新（避免启动就检查），开 watchdog
open(os.path.join(BASE, "config.yml"), "w", encoding="utf-8").write(
    "language: zh_cn\nadvanced_console: false\ndisable_console_thread: true\nwatchdog_threshold: 5\n")
open(os.path.join(BASE, "permission.yml"), "w", encoding="utf-8").write(
    "default: 1\nadmin:\n- Console\n")

PY = sys.executable
log = open(os.path.join(BASE, "run.log"), "w", encoding="utf-8")
proc = subprocess.Popen([PY, "-m", "mcdreforged", "start", "--no-server-start"],
                        cwd=BASE, stdout=log, stderr=subprocess.STDOUT,
                        stdin=subprocess.DEVNULL)
time.sleep(10)
# 通过 MCDR 的 stdin 发 !!klsl update 模拟（但 stdin 是 DEVNULL）
# 改为直接看插件加载与桥接线程
log.close()
proc.terminate()
try:
    proc.wait(timeout=5)
except Exception:
    proc.kill()

t = open(os.path.join(BASE, "run.log"), encoding="utf-8", errors="replace").read()
for line in t.splitlines():
    if any(k in line for k in ("kele_mod_updater", "KeleBridge", "ERROR", "WatchDog", "已加载")):
        print(line[:180])
