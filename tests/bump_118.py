# -*- coding: utf-8 -*-
"""升 1.0.18"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
EDITS = [
    (r"\build.gradle", "1.0.17", "1.0.18"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml", "1.0.17", "1.0.18"),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java", "1.0.17", "1.0.18"),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java", "1.0.17", "1.0.18"),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
