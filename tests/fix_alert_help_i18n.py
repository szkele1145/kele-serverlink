# -*- coding: utf-8 -*-
"""help 加 #告警 条目 + 多语言 key，命令内文案也走语言包。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
L = BASE + r"\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
zh["help.lag"] = "{0}告警 阈值 <tps> <mspt>  设置卡顿告警阈值（管理员）"
en["help.lag"] = "{0}lag threshold <tps> <mspt>  set lag alert thresholds (admin)"
zh["lag.title"] = "【卡顿告警】{0}\n当前：TPS < {1} 或 平均 tick > {2}ms\n设置：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100"
en["lag.title"] = "[Lag alert] {0}\nCurrent: TPS < {1} or avg tick > {2}ms\nSet: #lag threshold <tps> <mspt>, e.g. #lag threshold 17 100"
zh["lag.on"] = "已开启"
en["lag.on"] = "on"
zh["lag.off"] = "已关闭"
en["lag.off"] = "off"
zh["lag.set"] = "卡顿告警阈值已设为：TPS < {0} 或 平均 tick > {1}ms"
en["lag.set"] = "Lag thresholds set: TPS < {0} or avg tick > {1}ms"
zh["lag.usage"] = "用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100"
en["lag.usage"] = "Usage: #lag threshold <tps> <mspt>, e.g. #lag threshold 17 100"
zh["lag.badnum"] = "数值格式不对。用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100"
en["lag.badnum"] = "Bad number. Usage: #lag threshold <tps> <mspt>, e.g. #lag threshold 17 100"
for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang keys added")

P = BASE + r"\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) helpText 中在 help.switch 前加 help.lag
old = '''        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.switch", p)).append('\\n');'''
if old in t and 'help.lag' not in t:
    t = t.replace(old, '''        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.lag", p)).append('\\n');
''' + old, 1)
    print("  ok: help entry")

# 2) 命令内文案改 Lang.t
repls = [
    ('''                reply.accept("【卡顿告警】" + (on ? "已开启" : "已关闭")
                        + "\\n当前：TPS < " + curTps + " 或 平均 tick > " + curMs + "ms"
                        + "\\n设置：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");''',
     '''                reply.accept(Lang.t("lag.title",
                        on ? Lang.t("lag.on") : Lang.t("lag.off"), curTps, curMs));'''),
    ('''                    reply.accept("卡顿告警阈值已设为：TPS < " + tps
                            + " 或 平均 tick > " + ms + "ms");''',
     '''                    reply.accept(Lang.t("lag.set", tps, ms));'''),
    ('''                    reply.accept("数值格式不对。用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");''',
     '''                    reply.accept(Lang.t("lag.badnum"));'''),
    ('''                reply.accept("用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");''',
     '''                reply.accept(Lang.t("lag.usage"));'''),
]
for old_s, new_s in repls:
    if old_s in t:
        t = t.replace(old_s, new_s, 1)
        print("  ok: command i18n")
    else:
        print("  MISS:", old_s[:40])

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
