# -*- coding: utf-8 -*-
"""探查 CommandSystem 里状态命令与服务器访问方式。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()

# 1) 字段：有没有 server 访问
for m in re.finditer(r'private [\w<>,\[\] .]+ \w+;', t[:4000]):
    print("FIELD:", m.group(0))

# 2) 状态命令的方法名
i = t.find('sb.append("· 连接方式：")')
print("\nstatus anchor at", i)
if i > 0:
    # 往上找方法签名
    j = t.rfind("\n    private ", 0, i)
    k = t.find("{", j)
    print("METHOD:", t[j:k].strip()[:120])
    print("---- body head ----")
    print(t[k:k+700])
