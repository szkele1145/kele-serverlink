# -*- coding: utf-8 -*-
"""对比 mod 的 UpdateChecker.remoteInfo 与插件的 remote_info，找差异。"""
import io
import sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

P1 = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t1 = io.open(P1, encoding="utf-8").read()
i = t1.find("private RemoteInfo remoteInfo")
print("=== mod remoteInfo ===")
print(t1[i:i+1800])

P2 = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t2 = io.open(P2, encoding="utf-8").read()
j = t2.find("def remote_info(")
print("\n=== 插件 remote_info ===")
print(t2[j:j+1800])
