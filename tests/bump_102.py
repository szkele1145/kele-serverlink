# -*- coding: utf-8 -*-
"""版本 1.0.1 -> 1.0.2"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod"


def repl(path, pairs):
    p = BASE + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new in pairs:
        t = t.replace(old, new)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)
        print("ok:", path)
    else:
        print("NO CHANGE:", path)


repl(r"src\main\resources\META-INF\neoforge.mods.toml",
     [('version = "1.0.1"', 'version = "1.0.2"')])

# build.gradle：用正则（单双引号都兼容）
p = BASE + r"\build.gradle"
t = io.open(p, encoding="utf-8").read()
t2 = re.sub(r"(version\s*=\s*)['\"]1\.0\.1['\"]", r"\1'1.0.2'", t)
if t2 != t:
    io.open(p, "w", encoding="utf-8", newline="\n").write(t2)
    print("ok: build.gradle")
else:
    print("NO CHANGE: build.gradle")

repl(r"src\main\java\com\kele\serverlink\command\CommandSystem.java",
     [('public static final String VERSION = "1.0.1";',
       'public static final String VERSION = "1.0.2";')])

repl(r"src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     [('CURRENT_VERSION = "1.0.1";', 'CURRENT_VERSION = "1.0.2";')])

# 校验
for path in [r"build.gradle", r"src\main\resources\META-INF\neoforge.mods.toml"]:
    t = io.open(BASE + "\\" + path, encoding="utf-8").read()
    for line in t.splitlines():
        if "1.0.2" in line:
            print("  verify:", line.strip()[:80])
