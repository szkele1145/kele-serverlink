# -*- coding: utf-8 -*-
"""仓库整理：修正文档里的旧路径/旧名引用，并给归档文档加状态说明。"""
import io
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
REPO = r"F:\vibe coding工程\gugubot-qq-ws"

# 1) 全仓（md/java/gradle/py）把旧工程目录名替换为新名
TARGET_EXT = (".md", ".java", ".gradle", ".py", ".yml", ".toml", ".ini")
repl = [
    ("mod", "mod"),
    ("com.kele.serverlink", "com.kele.serverlink"),
]
changed = []
for root, dirs, files in os.walk(REPO):
    if ".git" in root or "build" in root or "__pycache__" in root:
        continue
    for fn in files:
        if not fn.endswith(TARGET_EXT):
            continue
        p = os.path.join(root, fn)
        try:
            t = io.open(p, encoding="utf-8", errors="replace").read()
        except Exception:
            continue
        o = t
        for a, b in repl:
            t = t.replace(a, b)
        if t != o:
            io.open(p, "w", encoding="utf-8", newline="\n").write(t)
            changed.append(os.path.relpath(p, REPO))

print("=== 路径已修正 ===")
for c in changed:
    print("  ", c)

# 2) 归档文档加状态说明
BANNER = (
    "> **归档说明**：本文档记录的是本项目的前身 —— 一个 MCDReforged 插件版本的历史\n"
    "> 开发记录，仅作追溯用途。当前项目已重构为单个 NeoForge mod「kele's ServerLink」，\n"
    "> 相关说明见仓库根 [README.md](../../README.md) 与 [HANDOFF.md](../HANDOFF.md)。\n"
    "> 文中出现的旧插件命名、目录结构与「插件侧/模组侧」的说法均为当时语境。\n\n"
)
for fn in ("改造说明.md", "通宵战报.md", "修复模式索引.md"):
    p = os.path.join(REPO, "docs", "legacy", fn)
    if not os.path.exists(p):
        print("MISSING:", p)
        continue
    t = io.open(p, encoding="utf-8").read()
    if "归档说明" in t[:400]:
        print("skip(banner exists):", fn)
        continue
    # 插到首个标题之后
    lines = t.split("\n")
    if lines and lines[0].startswith("#"):
        t = lines[0] + "\n\n" + BANNER + "\n".join(lines[1:]).lstrip("\n")
    else:
        t = BANNER + t
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("banner added:", fn)
