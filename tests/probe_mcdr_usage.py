# -*- coding: utf-8 -*-
import io, json, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"
zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
for k, v in zh.items():
    if "permission.yml" in str(v) or "示例" in str(v):
        print("ZH", k, "->", repr(v)[:180])
        print("EN", k, "->", repr(en.get(k))[:180])
print("=== code ===")
p = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(p, encoding="utf-8").read()
i = t.find("private boolean handleMcdr")
print(t[i:i+1000])
