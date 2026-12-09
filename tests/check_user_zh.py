# -*- coding: utf-8 -*-
"""检查「会发给用户的中文」是否都走了 Lang.t。

判据：字符串出现在 reply.accept / sendSuccess / sendFailure / Component.literal
等用户可见出口附近，且没被 Lang.t 包住。
"""
import io
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

STR = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
ZH = re.compile(r"[\u4e00-\u9fff]")

# 用户可见出口
OUTLETS = re.compile(
    r"(reply\.accept|sendSuccess|sendFailure|sendGroupMessage|sendUserMessage"
    r"|broadcastNotice|\.append\(|Component\.literal|setReply|replyText)")

hits = []
for dp, _, fs in os.walk(ROOT):
    for fn in fs:
        if not fn.endswith(".java"):
            continue
        p = os.path.join(dp, fn)
        rel = os.path.relpath(p, ROOT).replace("\\", "/")
        if rel.endswith("YamlConfig.java") or rel.endswith("ConfigDiff.java"):
            continue  # 配置模板 / 差异逻辑，不是用户文案
        lines = io.open(p, encoding="utf-8").read().split("\n")
        for i, line in enumerate(lines, 1):
            st = line.strip()
            if st.startswith("//") or st.startswith("*"):
                continue
            if "LOGGER" in line or "log." in line.lower():
                continue
            if not ZH.search(line):
                continue
            if "Lang.t(" in line:
                continue
            if not OUTLETS.search(line):
                continue
            hits.append((rel, i, st[:110]))

print("=== 可能发给用户但没国际化的中文 ===")
for r in hits:
    print(f"  {r[0]}:{r[1]}  {r[2]}")
print("\n共", len(hits), "处")
