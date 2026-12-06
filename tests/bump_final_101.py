# -*- coding: utf-8 -*-
"""版本 1.0.0 -> 1.0.1"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
EDITS = [
    (r"\build.gradle", "version = '1.0.0'", "version = '1.0.1'"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml",
     'version = "1.0.0"', 'version = "1.0.1"'),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java",
     'VERSION = "1.0.0"', 'VERSION = "1.0.1"'),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     'CURRENT_VERSION = "1.0.0"', 'CURRENT_VERSION = "1.0.1"'),
]
for rel, a, b in EDITS:
    p = R + rel
    t = io.open(p, encoding="utf-8").read()
    if a in t:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
