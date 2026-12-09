# -*- coding: utf-8 -*-
"""把 subagent 翻译结果合并回语言包。"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
LANG = os.path.join(BASE, "mod", "src", "main", "resources", "keleserverlink", "lang")
DONE = os.path.join(BASE, "tests", "i18n_done")

zh = json.load(io.open(os.path.join(LANG, "zh_cn.json"), encoding="utf-8"))
en = json.load(io.open(os.path.join(LANG, "en_us.json"), encoding="utf-8"))

applied = 0
missing = []
for fn in sorted(os.listdir(DONE)):
    if not fn.endswith(".json"):
        continue
    data = json.load(io.open(os.path.join(DONE, fn), encoding="utf-8"))
    for k, v in data.items():
        v = str(v).strip()
        if not v:
            continue
        if k not in zh:
            missing.append(k)
            continue
        en[k] = v
        applied += 1

for name, data in (("zh_cn.json", zh), ("en_us.json", en)):
    p = os.path.join(LANG, name)
    with io.open(p, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, ensure_ascii=False, indent=2, sort_keys=True)
    print("wrote", name, len(data), "keys")

print("applied:", applied, "| skipped(missing zh):", len(missing))

bad = [(k, v) for k, v in en.items() if re.search(r"[\u4e00-\u9fff]", v)]
print("en 仍含中文:", len(bad))
io.open(os.path.join(BASE, "tests", "_i18n_remaining.txt"), "w",
        encoding="utf-8", newline="\n").write(
    "\n".join(f"{k}\t{v}" for k, v in bad))
for k, v in bad[:15]:
    print("  ", k, "->", v[:70])
