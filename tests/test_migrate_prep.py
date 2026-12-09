# -*- coding: utf-8 -*-
"""配置迁移端到端测试准备：
1) 写一个「旧版」配置（带手写注释、改过的值、旧版才有的键）
2) 删除 .template.md5 缓存（模拟模组刚升级）
"""
import io
import os
import shutil
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
RUN = r"F:\vibe coding工程\gugubot-qq-ws\mod\run\config\keleserverlink"
CFG = os.path.join(RUN, "config.yml")

OLD = """# ================= 我的服务器配置 =================
# 手写注释：注释必须保留！
# ================================================

Kele:
  command_prefix: "#!"
  group_admin: true
  show_message_in_console: true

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
      forward_group_ids:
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
  key_words:
    enable: true
  old_version_only_key: "这个键新版已经没有"
"""

for f in (CFG, CFG + ".template.md5", CFG + ".bak"):
    p = os.path.join(RUN, os.path.basename(f))
    if os.path.exists(p):
        os.remove(p)
io.open(CFG, "w", encoding="utf-8", newline="\n").write(OLD)
print("old config written, lines:", len(OLD.splitlines()))
