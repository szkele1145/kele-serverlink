# -*- coding: utf-8 -*-
import io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t = io.open(P, encoding="utf-8").read()
i = t.find("private static java.nio.file.Path localJarPath()")
if i < 0:
    i = t.find("localJarPath()")
print(t[i:i+2200])
