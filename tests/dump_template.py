# -*- coding: utf-8 -*-
"""导出默认模板到文件，检查第 26 行附近。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

t = io.open(P, encoding="utf-8").read()
i = t.find("public static String defaultConfigYaml()")
seg = t[i:]
# 收集所有 "..." 形式的字符串字面量（逐行）
out = []
for l in seg.split("\n"):
    m = re.match(r'\s*"(.*)",?\s*$', l)
    if m:
        s = m.group(1)
        s = s.replace('\\"', '"').replace("\\\\", "\\")
        out.append(s)
    if out and 'return' in l and 'join' in l:
        break

print("lines collected:", len(out))
for n, l in enumerate(out[18:34], 19):
    print(n, '|', repr(l[:110]))
io.open(r"F:\vibe coding工程\gugubot-qq-ws\tests\_default_template.yaml", "w",
        encoding="utf-8", newline="\n").write("\n".join(out))
