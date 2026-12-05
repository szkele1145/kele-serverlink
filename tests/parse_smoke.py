# -*- coding: utf-8 -*-
"""解析 mock 日志里的 ACTION 与回复文本（避免 shell 引号问题）。"""
import io
import json
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

path = r"F:\vibe coding工程\gugubot-qq-ws\mock_onebot.log"
try:
    text = io.open(path, encoding="utf-8", errors="replace").read()
except FileNotFoundError:
    print("mock log missing")
    raise SystemExit(0)

# 每个 ACTION 行可能含 JSON 参数；逐行取
n = 0
for line in text.splitlines():
    if "ACTION " not in line:
        continue
    m = re.search(r"ACTION (\w+) params=(.*)$", line)
    if not m:
        continue
    action, payload = m.group(1), m.group(2)
    n += 1
    texts = ""
    try:
        d = json.loads(payload)
        parts = []
        for seg in d.get("message", []):
            if isinstance(seg, dict) and seg.get("type") == "text":
                parts.append(seg.get("data", {}).get("text", ""))
        texts = "".join(parts).replace("\n", " / ")
    except Exception:
        texts = payload[:80]
    print(f"{n:02d}. {action}: {texts[:160]}")

print(f"\ntotal actions: {n}")
