# -*- coding: utf-8 -*-
"""列出 YamlConfig 的所有 public 方法。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

t = io.open(P, encoding="utf-8").read()
for m in re.finditer(r'public [\w<>,\[\] .]+ (\w+)\(([^)]*)\)', t):
    print(m.group(1), '(', m.group(2)[:60], ')')
