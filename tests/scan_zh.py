# -*- coding: utf-8 -*-
"""扫描源码里所有面向用户的中文字符串（待国际化）。"""
import io
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

# 匹配字符串字面量里含中文的
PAT = re.compile(r'"((?:[^"\\]|\\.)*[\u4e00-\u9fff](?:[^"\\]|\\.)*)"')
SKIP_FILES = {"Lang.java"}

rows = []
for dirpath, _, files in os.walk(ROOT):
    for fn in files:
        if not fn.endswith(".java"):
            continue
        if fn in SKIP_FILES:
            continue
        p = os.path.join(dirpath, fn)
        t = io.open(p, encoding="utf-8").read()
        for m in PAT.finditer(t):
            s = m.group(1)
            if len(s) < 2:
                continue
            ln = t[:m.start()].count("\n") + 1
            rel = os.path.relpath(p, ROOT).replace("\\", "/")
            rows.append((rel, ln, s))

# 按文件分组统计
from collections import Counter
c = Counter(r[0] for r in rows)
print("=== 含中文字符串的文件（数量）===")
for f, n in c.most_common():
    print(f"  {n:4d}  {f}")
print("\n总数:", len(rows))
io.open(r"F:\vibe coding工程\gugubot-qq-ws\tests\_zh_strings.txt", "w",
        encoding="utf-8", newline="\n").write(
    "\n".join(f"{r[0]}:{r[1]}\t{r[2]}" for r in rows))
print("明细已写入 tests/_zh_strings.txt")
