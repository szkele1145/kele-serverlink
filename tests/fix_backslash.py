# -*- coding: utf-8 -*-
"""修掉 Lang.tl(lang, \"key\") 里的多余反斜杠。"""
import io
import os
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

BAD = 'Lang.tl(lang, \\"'
GOOD = 'Lang.tl(lang, "'

n = 0
for dp, _, fs in os.walk(ROOT):
    for fn in fs:
        if not fn.endswith(".java"):
            continue
        p = os.path.join(dp, fn)
        t = io.open(p, encoding="utf-8").read()
        if BAD not in t:
            continue
        cnt = t.count(BAD)
        t = t.replace(BAD, GOOD)
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)
        print("  fixed", os.path.relpath(p, ROOT), cnt)
        n += cnt
print("total:", n)
