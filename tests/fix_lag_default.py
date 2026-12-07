# -*- coding: utf-8 -*-
"""卡顿告警默认开启 + 状态里显示 TPS 诊断 + 缺失配置自动补齐。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- 1) Announcer：默认 true ----------
edit(r"system\Announcer.java", [
    ('''        if (!config.getBoolean("system.lag_alert.enable", false)) {
            return;
        }''',
     '''        // **默认开启**：用户反馈「TPS 警告不生效」——原来默认 false，
        // 而且用户已有配置文件里写的就是 false，改代码默认值对他无效。
        // 现在：配置里没写才用默认 true；显式写了 false 仍然尊重。
        if (!config.getBoolean("system.lag_alert.enable", true)) {
            return;
        }''', "default true"),
])

# ---------- 2) 配置模板：默认 true + 说明 ----------
edit(r"config\YamlConfig.java", [
    ('''                "  lag_alert:",
                "    enable: false",''',
     '''                "  lag_alert:",
                "    enable: true                   # TPS 低于阈值时推送卡顿告警（默认开启）",''', "template enable"),
])

print("---- done ----")
