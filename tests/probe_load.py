# -*- coding: utf-8 -*-
"""看 YamlConfig.load 与 MiniYaml 的 API。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

t = io.open(R + r"\config\YamlConfig.java", encoding="utf-8").read()
i = t.find("public void load()")
j = t.find("public synchronized void save()")
print("==== load() ====")
print(t[i:j])

print("\n==== MiniYaml public API ====")
t2 = io.open(R + r"\config\MiniYaml.java", encoding="utf-8").read()
for m in re.finditer(r'public static [\w<>,\[\] .]+ (\w+)\(([^)]*)\)', t2):
    print(" ", m.group(1), "(", m.group(2)[:60], ")")
