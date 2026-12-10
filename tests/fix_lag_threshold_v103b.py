# -*- coding: utf-8 -*-
"""按实际行内容修阈值（旧 15/10 当没配）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) 判定里的 rawThreshold（第 728 行附近）
old = '''        double rawThreshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        double threshold = rawThreshold;'''
new = '''        double rawThreshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        // 旧模板默认 15 视为没配 → 用新默认 17（内存生效，不写用户文件）
        if (rawThreshold == 15.0) {
            rawThreshold = 17.0;
        }
        double threshold = rawThreshold;'''
assert old in t, "rawThreshold"
t = t.replace(old, new, 1)

# 2) sustain（第 744 行附近）
old2 = '''        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);
        if (needSeconds < 1) {'''
new2 = '''        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);
        // 旧模板默认 10 秒视为没配 → 用新默认 2 秒
        if (needSeconds == 10) {
            needSeconds = 2;
        }
        if (needSeconds < 1) {'''
assert old2 in t, "sustain"
t = t.replace(old2, new2, 1)

# 3) 状态显示（第 489 行附近）
old3 = '''        double thr = config.getDouble("system.lag_alert.tps_threshold", 17.0);'''
new3 = '''        double thr = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        if (thr == 15.0) {
            thr = 17.0;
        }'''
assert old3 in t, "display"
t = t.replace(old3, new3, 1)

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
