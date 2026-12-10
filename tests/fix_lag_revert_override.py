# -*- coding: utf-8 -*-
"""回退错误的阈值覆盖：用户配 15 就是 15，不强制改 17。

只在配置文件**没有这个键**时用默认值（getDouble 的 default 参数本来就
干这事）。之前把 15/10 当"没配"是错的 —— 那是用户在配置里显式写的。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 回退三处
t = t.replace('''        // 旧模板默认 15 视为没配 → 用新默认 17（内存生效，不写用户文件）
        if (rawThreshold == 15.0) {
            rawThreshold = 17.0;
        }
''', '')
t = t.replace('''        // 旧模板默认 10 秒视为没配 → 用新默认 2 秒
        if (needSeconds == 10) {
            needSeconds = 2;
        }
''', '')
t = t.replace('''        if (thr == 15.0) {
            thr = 17.0;
        }
''', '')

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("reverted override")
else:
    print("no change")
