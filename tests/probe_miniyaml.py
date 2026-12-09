# -*- coding: utf-8 -*-
"""看 MiniYaml.parse 对异常格式的处理。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\MiniYaml.java"

t = io.open(P, encoding="utf-8").read()
i = t.find("public static Map<String, Object> parse")
j = t.find("public static String dump")
print(t[i:j][:3000])
