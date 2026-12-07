# -*- coding: utf-8 -*-
"""打印 tickLagAlert 的真实代码（含注释）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"

t = io.open(P, encoding="utf-8").read()
i = t.find("private void tickLagAlert()")
assert i > 0, "not found"
j = t.find("\n    private List<String> targetGroups", i)
seg = t[i:j]
print(seg[:3200])
