# -*- coding: utf-8 -*-
"""mod 合并时按内容去重（on_info 与 reply 可能抓到同一行）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''                byToken.computeIfAbsent(token, x -> new java.util.ArrayList<>())
                        .add(msg.replaceAll("§.", ""));'''
new = '''                String clean = msg.replaceAll("§.", "");
                java.util.List<String> lines =
                        byToken.computeIfAbsent(token, x -> new java.util.ArrayList<>());
                if (!lines.contains(clean)) {
                    lines.add(clean);
                }'''
assert old in t, "dedup anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
