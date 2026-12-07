# -*- coding: utf-8 -*-
"""targetGroups 完整逻辑 + YamlConfig.getBoolean 行为。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

t = io.open(R + r"\system\Announcer.java", encoding="utf-8").read()
i = t.find("private List<String> targetGroups(String path)")
j = t.find("\n    }", i)
print(t[i:j + 6])

print("\n===== getBoolean =====")
t2 = io.open(R + r"\config\YamlConfig.java", encoding="utf-8").read()
k = t2.find("public boolean getBoolean")
seg = t2[k:k + 700]
for ln in seg.splitlines():
    s = ln.strip()
    if s.startswith("//") or s.startswith("*"):
        continue
    print(s)
