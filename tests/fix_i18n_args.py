# -*- coding: utf-8 -*-
"""找出所有参数丢失的 Lang.t 调用（原本是 Lang.t("k.x", arg)）。

判断：Lang.t("k.xxx") 后面紧跟 , 或 ) 但原调用有参数 → 丢失。
做法：用 git diff 对比替换前的版本，恢复参数。
"""
import io
import json
import os
import re
import subprocess
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
ROOT = os.path.join(BASE, "mod", "src", "main", "java", "com\\kele\\serverlink")

# 从替换前的 commit 取原文
PREV = "6e68786"

files = []
for dp, _, fs in os.walk(ROOT):
    for fn in fs:
        if fn.endswith(".java"):
            files.append(os.path.join(dp, fn))

CALL = re.compile(r'Lang\.t\("([^"]+)"((?:\s*,\s*[^;]*?)?)\)\s*([;,.)\]])')

total_fixed = 0
for p in files:
    rel = os.path.relpath(p, BASE).replace("\\", "/")
    try:
        old = subprocess.run(["git", "show", f"{PREV}:{rel}"], cwd=BASE,
                             capture_output=True, timeout=30).stdout.decode("utf-8", "replace")
    except Exception:
        continue
    if not old:
        continue
    t = io.open(p, encoding="utf-8").read()
    # 旧版里对应位置：找 "中文" 字符串 → 它的调用形式
    # 简化：旧版里含中文的行，提取 Lang.t 之外的原始拼接
    o = t
    # 找出所有 Lang.t("k.xxx") 后没有逗号的情况 → 这些是「可能丢参数」
    for m in re.finditer(r'Lang\.t\("(k\.[a-f0-9]+)"\)', t):
        key = m.group(1)
        # 在旧版里找这个 key 对应的中文原文 —— manifest 反查
        pass
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)

print("manifest 反查需要单独做")
