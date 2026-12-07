# -*- coding: utf-8 -*-
"""#状态 里加 TPS / 告警门槛诊断。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
i = t.find("状态")
# 找到 status 构建里的行（含「在线」或「连接方式」）
anchor = "· 连接方式："
idx = t.find(anchor)
print("anchor at", idx)
if idx > 0:
    # 找该字符串所在语句结尾（;）
    seg_end = t.find(";", idx)
    line_start = t.rfind("\n", 0, idx) + 1
    insertion = t[line_start:seg_end + 1]
    print("LINE:", insertion[:200])
