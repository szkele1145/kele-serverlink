# -*- coding: utf-8 -*-
import io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P1 = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t1 = io.open(P1, encoding="utf-8").read()
i = t1.find("// **MD5 优先**")
print("=== mod 判定 ===")
print(t1[i:i+2400])
P2 = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t2 = io.open(P2, encoding="utf-8").read()
j = t2.find("# **按日期判断**")
print("\n=== 插件判定 ===")
print(t2[j:j+2400])
