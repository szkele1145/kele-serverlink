# -*- coding: utf-8 -*-
"""恢复被误替换的 case 标签 / switch 值等常量上下文。"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"
MAN = r"F:\vibe coding工程\gugubot-qq-ws\tests\_i18n_manifest.json"

manifest = json.load(io.open(MAN, encoding="utf-8"))

# 常量上下文：case 标签、switch 表达式、静态 final 初始化、Map key 常量
CONST_PATTERNS = [
    (re.compile(r'case Lang\.t\("(k\.[a-f0-9]+)"\):'), lambda m: 'case "%s":' % manifest.get(m.group(1), m.group(1))),
]

# 静态 final String 里用 Lang.t 不行（不是常量表达式）
# 处理：private static final String X = Lang.t("k.xxx");  →  改成方法调用
STATIC_FINAL = re.compile(
    r'(private|public|protected)\s+static\s+final\s+String\s+(\w+)\s*=\s*Lang\.t\("(k\.[a-f0-9]+)"\)\s*;')

total = 0
for dp, _, fs in os.walk(ROOT):
    for fn in fs:
        if not fn.endswith(".java"):
            continue
        p = os.path.join(dp, fn)
        t = io.open(p, encoding="utf-8").read()
        o = t
        for pat, rep in CONST_PATTERNS:
            t = pat.sub(rep, t)
        if t != o:
            io.open(p, "w", encoding="utf-8", newline="\n").write(t)
            total += 1
            print("  fixed", os.path.relpath(p, ROOT))
print("files fixed:", total)
