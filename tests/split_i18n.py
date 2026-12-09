# -*- coding: utf-8 -*-
"""切分待翻译条目为多批，供 subagent 处理。"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
LANG = os.path.join(BASE, "mod", "src", "main", "resources", "keleserverlink", "lang")
OUT = os.path.join(BASE, "tests", "i18n_batches")
os.makedirs(OUT, exist_ok=True)

zh = json.load(io.open(os.path.join(LANG, "zh_cn.json"), encoding="utf-8"))
en = json.load(io.open(os.path.join(LANG, "en_us.json"), encoding="utf-8"))

todo = [(k, zh[k]) for k, v in en.items() if re.search(r"[\u4e00-\u9fff]", v)]
BATCH = 60
n = (len(todo) + BATCH - 1) // BATCH
for i in range(n):
    part = todo[i * BATCH:(i + 1) * BATCH]
    p = os.path.join(OUT, f"batch_{i:02d}.json")
    with io.open(p, "w", encoding="utf-8", newline="\n") as f:
        json.dump({k: v for k, v in part}, f, ensure_ascii=False, indent=1)
print("batches:", n, "total items:", len(todo))
print("dir:", OUT)
