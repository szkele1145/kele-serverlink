# -*- coding: utf-8 -*-
"""查 MiniYaml 的缩进检查逻辑。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\MiniYaml.java"

t = io.open(P, encoding="utf-8").read()
i = t.find("缩进异常")
print(t[max(0, i-2500):i+600])
