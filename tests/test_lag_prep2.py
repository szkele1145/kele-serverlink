# -*- coding: utf-8 -*-
"""补全测试配置：lag_alert 完整段 + 告警群。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
CFG = r"F:\vibe coding工程\gugubot-qq-ws\mod\run\config\keleserverlink\config.yml"

t = io.open(CFG, encoding="utf-8").read()

# lag_alert 段补全
old = """  lag_alert:
    enable: true
"""
new = """  lag_alert:
    enable: true
    tps_threshold: 19.5
    sustain_seconds: 2
    cooldown_seconds: 10
    groups:
      - 1135458138
"""
if old in t:
    t = t.replace(old, new, 1)
    print("lag_alert completed")
else:
    print("MISS lag_alert anchor")

io.open(CFG, "w", encoding="utf-8", newline="\n").write(t)

for m in re.finditer(r'lag_alert:[\s\S]*?(?=\n  \w)', t):
    print(m.group(0))
