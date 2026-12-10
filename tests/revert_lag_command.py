# -*- coding: utf-8 -*-
"""撤销 #告警 命令改动（用户自己改配置文件）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 删拦截块
import re
t = re.sub(r'\s*// ---- 卡顿告警配置（#告警[^\n]*\n\s*if \("告警"\.equals\(sub\).*?\n\s*\}\n', '\n', t, count=1, flags=re.S)
# 删 replyForLag 赋值
t = t.replace('        replyForLag = reply;\n', '')
# 删 replyForLag 字段和方法（如果存在）
t = re.sub(r'\s*/\*\* 供 handleLagConfig 使用的回复出口[^\n]*\n\s*private java\.util\.function\.Consumer<String> replyForLag;\n', '\n', t, count=1, flags=re.S)

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("reverted")
else:
    print("no change")

print("handleLagConfig calls:", t.count("handleLagConfig"))
