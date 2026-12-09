# -*- coding: utf-8 -*-
"""实测配置差异更新：
1) 造一个「旧版配置」（缺 tick_ms_threshold 等新项），带用户手写注释
2) 起服务器 → 检查：原有内容一字未动、缺失项被追加、注释保留
"""
import io
import os
import shutil
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
RUN = r"F:\vibe coding工程\gugubot-qq-ws\mod\run\config\keleserverlink"
CFG = os.path.join(RUN, "config.yml")

# 用户手写的旧配置（含注释、含改过的值）
OLD = """# 我的服务器配置 —— 手写注释请勿丢失
connector:
  QQ:
    type: onebot
    host: 127.0.0.1
    port: 15630
    token: "test-token-123"
    mode: external
    permissions:
      admin_ids:
        - 1904062621
      group_ids:
        - 1135458138
system:
  announce:
    enable: false
    groups:
      - 1135458138
  lag_alert:
    enable: true
    tps_threshold: 15
    groups:
      - 1135458138
"""

shutil.copy(CFG, CFG + ".orig_backup")
io.open(CFG, "w", encoding="utf-8", newline="\n").write(OLD)
print("wrote old-style config, bytes =", len(OLD))
print("missing from defaults: tick_ms_threshold, sustain_seconds, cooldown_seconds,")
print("                     announce.items, many others")
