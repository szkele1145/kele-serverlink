# -*- coding: utf-8 -*-
"""把所有类的 LOGGER 换成 KeleFileLog（同时写控制台 + config 目录独立日志）。"""
import glob
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

PATTERN = re.compile(
    r"private static final Logger LOGGER =\s*LoggerFactory\.getLogger\(([^)]+)\);")

changed = []
for f in glob.glob(ROOT + r"\**\*.java", recursive=True):
    t = io.open(f, encoding="utf-8").read()
    if "KeleFileLog" in t:
        continue
    m = PATTERN.search(t)
    if not m:
        continue
    t = PATTERN.sub(
        "private static final KeleFileLog LOGGER = KeleFileLog.get(\\1);", t, count=1)
    # 加 import（放在 package 之后的第一处 import 前）
    if "import com.kele.serverlink.util.KeleFileLog;" not in t:
        idx = t.find("import ")
        if idx > 0:
            t = t[:idx] + "import com.kele.serverlink.util.KeleFileLog;\n" + t[idx:]
        else:
            # 没有 import 段的类
            pkg_end = t.find("\n", t.find("package "))
            t = t[:pkg_end + 1] + "\nimport com.kele.serverlink.util.KeleFileLog;\n" + t[pkg_end + 1:]
    io.open(f, "w", encoding="utf-8", newline="\n").write(t)
    changed.append(f.split("\\")[-1])

print("replaced:", len(changed))
for c in sorted(changed):
    print("  ", c)
