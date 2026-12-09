# -*- coding: utf-8 -*-
"""模拟 1.0.1hotfix2 的真实配置（当前线上模板形态），验证迁移。"""
import io
import os
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
RUN = r"F:\vibe coding工程\gugubot-qq-ws\mod\run\config\keleserverlink"
CFG = os.path.join(RUN, "config.yml")

# 取当前（新版模板迁移后的）配置当"旧版"，只改几个值当作"用户改过的"
t = io.open(CFG, encoding="utf-8").read()

# 删掉一些新版才有的键（模拟旧版没有）
import re
for key in ["tick_ms_threshold", "sustain_seconds", "download_mirror", "ingame"]:
    t = re.sub(r"\n\s*" + key + r":[^\n]*", "", t)

# 删掉 template.md5 缓存（模拟换模组）
for f in (CFG + ".template.md5", CFG + ".bak"):
    if os.path.exists(f):
        os.remove(f)

io.open(CFG, "w", encoding="utf-8", newline="\n").write(t)
print("simulated old-version config written")
