# -*- coding: utf-8 -*-
"""修复：命令名判断被国际化了。

命令名（"广播" / "定时消息" 等）是**标识符**，不是文案 —— 不能跟着当前
语言翻译，否则切到英文后命令就匹配不上（真机踩过：英文模式 #广播
变成「未知命令」）。

处理：把所有 `Lang.t("k.xxx").equals(...)` / `equals(Lang.t(...))` 形式
还原成字面量。字面量从 manifest 反查。
"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
ROOT = os.path.join(BASE, "mod", "src", "main", "java", "com", "kele", "serverlink")
MAN = json.load(io.open(os.path.join(BASE, "tests", "_i18n_manifest.json"), encoding="utf-8"))

# 形如 Lang.t("k.xxx") 用在 equals / startsWith / switch 等「标识符位置」
IDENT = re.compile(r'Lang\.t\("(k\.[a-f0-9]+)"\)')

# 识别「标识符位置」：该表达式的结果被用于 equals / switch case / contains
# 简单做法：只修复明确是标识符的 —— 紧跟在 equals(...) 里的，或本身是
# 被 equals 的参数。用启发式：Lang.t(...) 出现在
#   X.equals(Lang.t(...))  或  Lang.t(...).equals(X)  或
#   case Lang.t(...)  或  Lang.t(...).startsWith
IDENT_CTX = re.compile(
    r'([\w.]+)\.equals\(Lang\.t\("(k\.[a-f0-9]+)"\)\)'
    r'|Lang\.t\("(k\.[a-f0-9]+)"\)\.equals\(([\w.]+)\)'
    r'|case Lang\.t\("(k\.[a-f0-9]+)"\)')

total = 0
for dp, _, fs in os.walk(ROOT):
    for fn in fs:
        if not fn.endswith(".java"):
            continue
        p = os.path.join(dp, fn)
        t = io.open(p, encoding="utf-8").read()
        o = t

        def rep1(m):
            global total
            key = m.group(2)
            val = MAN.get(key)
            if val is None:
                return m.group(0)
            total += 1
            return '%s.equals("%s")' % (m.group(1), val)

        def rep2(m):
            global total
            key = m.group(3)
            val = MAN.get(key)
            if val is None:
                return m.group(0)
            total += 1
            return '"%s".equals(%s)' % (val, m.group(4))

        def rep3(m):
            global total
            key = m.group(5)
            val = MAN.get(key)
            if val is None:
                return m.group(0)
            total += 1
            return 'case "%s":' % val

        t = IDENT_CTX.sub(lambda m: rep1(m) if m.group(2) else (rep2(m) if m.group(3) else rep3(m)), t)

        if t != o:
            io.open(p, "w", encoding="utf-8", newline="\n").write(t)
            print("  fixed", os.path.relpath(p, ROOT))
print("total identifier fixes:", total)
