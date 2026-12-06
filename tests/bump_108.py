# -*- coding: utf-8 -*-
"""补 setGroupNames 调用 + 升 1.0.8。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
P = R + r"\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
old = "        commandSystem = new CommandSystem(config, boundSystem, gateway);"
if old in t:
    t = t.replace(old, old + "\n        commandSystem.setGroupNames(groupNames);", 1)
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("ok: setGroupNames call")
else:
    print("!! MISS: commandSystem ctor")

# 版本 1.0.7 -> 1.0.8
EDITS = [
    (r"\build.gradle", "version = '1.0.7'", "version = '1.0.8'"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml",
     'version = "1.0.7"', 'version = "1.0.8"'),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java",
     'VERSION = "1.0.7"', 'VERSION = "1.0.8"'),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     'CURRENT_VERSION = "1.0.7"', 'CURRENT_VERSION = "1.0.8"'),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
