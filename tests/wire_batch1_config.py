# -*- coding: utf-8 -*-
"""配置模板补批次 1 的段：bound_notice / config_check / startup_command / 默认 exclude_ids。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"
t = io.open(P, encoding="utf-8").read()
orig = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 在 system: 的 ban_words 之前插入 bound_notice / config_check / startup_command
rep('''                "system:",
                "  ban_words:",
                "    enable: false",''',
    '''                "system:",
                "  bound_notice:          # 群成员未绑定时提示一次（10 分钟内不重复）",
                "    enable: false",
                "    exclude_ids:         # 这些用户的消息完全忽略（如 Q群管家）",
                "      -",
                "  config_check:          # #配置检验",
                "    enable: true",
                "  startup_command:       # 开服自动执行的命令（按顺序）",
                "    enable: false",
                "    commands:",
                "      # - \\"gamerule keepInventory true\\"",
                "      # - \\"difficulty normal\\"",
                "  ban_words:",
                "    enable: false",''', "config sections")

if t != orig:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
