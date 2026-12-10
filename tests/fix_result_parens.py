# -*- coding: utf-8 -*-
"""修复 Result 正则替换丢掉的 ); —— 每个 return new Result(...) 末尾补上。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
lines = io.open(P, encoding="utf-8").read().splitlines()
out = []
for i, line in enumerate(lines):
    stripped = line.strip()
    # 如果上一行区域有未闭合的 new Result(，且当前行是纯 } 结尾 → 补 );
    if stripped == "}" and i > 0:
        # 往前找最近的 return new Result
        j = i - 1
        while j >= 0 and j > i - 30:
            if "return new Result(" in lines[j]:
                # 检查中间行是否有 );
                chunk = "\n".join(lines[j:i])
                if ");" not in chunk:
                    indent = line[:len(line) - len(line.lstrip())]
                    out.append(indent + ");")
                break
            j -= 1
    out.append(line)

t = "\n".join(out)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("fixed", len(out), "lines")
