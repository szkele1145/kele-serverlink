# -*- coding: utf-8 -*-
"""读取 tickLagAlert 完整逻辑 + TickStats 结构。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

A = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"
B = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\mc\ServerQuery.java"

t = io.open(A, encoding="utf-8").read()
i = t.find("private void tickLagAlert()")
j = t.find("\n    // ---", i + 10)
if j < 0:
    j = i + 4000
body = t[i:j]
# 只打印关键行（去掉乱码注释）
for ln in body.splitlines():
    s = ln.strip()
    if s.startswith("//") or s.startswith("*") or s.startswith("/*"):
        continue
    if not s:
        continue
    print(s)

print("\n======== TickStats ========")
t2 = io.open(B, encoding="utf-8").read()
k = t2.find("public static final class TickStats")
print(t2[k:k+1600])
