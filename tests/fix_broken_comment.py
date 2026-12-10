# -*- coding: utf-8 -*-
"""修复被拼接坏的第 43 行注释。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
lines = io.open(P, encoding="utf-8").read().splitlines()
out = []
for line in lines:
    s = line.strip()
    if s.startswith("/**") and s.count("*/") == 1 and not s.endswith("*/"):
        # 注释被拼接：保留 /** 到第一个 */ 的部分，剩下的另起一行
        first_end = s.find("*/")
        rest = s[first_end + 2:].strip()
        indent = line[:len(line) - len(line.lstrip())]
        out.append(indent + s[:first_end + 2])
        if rest:
            if rest.startswith("/**"):
                out.append(indent + rest)
            else:
                out.append(indent + "/** " + rest + " */")
    else:
        out.append(line)
io.open(P, "w", encoding="utf-8", newline="\n").write("\n".join(out))
print("fixed")
