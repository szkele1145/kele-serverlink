# -*- coding: utf-8 -*-
"""端到端验证卡顿告警：
1) 起 mock onebot + runServer
2) 用 config 里的 sustain_seconds=2 / threshold=17 降低门槛
3) 用 /execute 或大量实体压 TPS（或直接调低阈值验证逻辑）
"""
import io
import os
import subprocess
import sys
import time

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
RUN = os.path.join(BASE, "mod", "run", "config", "keleserverlink")

# 1) 改测试配置：告警开启 + 门槛极低 + 持续 2 秒
cfg = os.path.join(RUN, "config.yml")
t = io.open(cfg, encoding="utf-8").read()
import re
t = re.sub(r'(lag_alert:\s*\n\s*enable:)\s*\w+', r'\1 true', t)
t = re.sub(r'(lag_alert:[\s\S]*?tps_threshold:)\s*[\d.]+', r'\1 19.5', t)
t = re.sub(r'(lag_alert:[\s\S]*?sustain_seconds:)\s*\d+', r'\1 2', t)
t = re.sub(r'(lag_alert:[\s\S]*?cooldown_seconds:)\s*\d+', r'\1 10', t)
io.open(cfg, "w", encoding="utf-8", newline="\n").write(t)
print("config patched")
for m in re.finditer(r'lag_alert:[\s\S]*?groups:', t):
    print(m.group(0))
