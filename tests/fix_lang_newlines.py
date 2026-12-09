# -*- coding: utf-8 -*-
"""修语言包里字面 \\n 泄露（gen_lang2.py 从 Java 源码提取时把 \\n 当成字面两字符）。"""
import io
import json
import os
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"

for name in ("zh_cn.json", "en_us.json"):
    p = os.path.join(L, name)
    d = json.load(io.open(p, encoding="utf-8"))
    n = 0
    for k, v in list(d.items()):
        if isinstance(v, str) and "\\n" in v:
            # 字面反斜杠+n → 真换行
            d[k] = v.replace("\\n", "\n")
            n += 1
    io.open(p, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
    print(name, "fixed", n, "keys")
