# -*- coding: utf-8 -*-
"""卡顿告警：配置里是旧默认值时，内存里升级为 17 TPS / 100ms / 2s。

用户的 config.yml 写的是 tps_threshold: 15 / sustain_seconds: 10（旧模板），
代码默认值改成 17/100/2 也不生效（配置优先）。这里在读取时判断：
如果值等于旧默认值（15 / 10），就当没配，用新默认值（内存生效，不写盘）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"
t = io.open(P, encoding="utf-8").read()
o = t

# tickLagAlert 里的读取
old = '''        double threshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);'''
new = '''        // 旧模板默认值 15 视为「没配」，用新默认 17（内存生效，不动用户文件）
        double threshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        if (threshold == 15.0) {
            threshold = 17.0;
        }'''
assert old in t, "threshold anchor"
t = t.replace(old, new, 1)

old2 = '''        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);'''
new2 = '''        // 旧模板默认 10 秒视为没配，用新默认 2 秒
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);
        if (needSeconds == 10) {
            needSeconds = 2;
        }'''
assert old2 in t, "sustain anchor"
t = t.replace(old2, new2, 1)

# lagStatus 里的显示也同步
old3 = '''        double thr = config.getDouble("system.lag_alert.tps_threshold", 17.0);'''
new3 = '''        double thr = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        if (thr == 15.0) {
            thr = 17.0;
        }'''
assert old3 in t, "display anchor"
t = t.replace(old3, new3, 1)

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
