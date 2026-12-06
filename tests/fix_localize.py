# -*- coding: utf-8 -*-
"""成就/死亡播报改中文 + 升 1.0.14。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
P = R + r"\src\main\java\com\kele\serverlink\mc\GameEventBroadcaster.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 成就标题
rep('''        String title = display.getTitle().getString();''',
    '''        // 服务端 locale 是 en_us，getString() 永远英文 → 先查 zh_cn
        LocalizedNames.ensureLoaded(player.getServer());
        String title = LocalizedNames.text(display.getTitle());''', "advancement title")

# 死亡消息
rep('''        String text = deathMsg == null ? "" : deathMsg.getString();''',
    '''        LocalizedNames.ensureLoaded(player.getServer());
        String text = deathMsg == null ? "" : LocalizedNames.text(deathMsg);''', "death message")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")

# 升 1.0.14
EDITS = [
    (r"\build.gradle", "1.0.13", "1.0.14"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml", "1.0.13", "1.0.14"),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java", "1.0.13", "1.0.14"),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java", "1.0.13", "1.0.14"),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
