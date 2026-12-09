# -*- coding: utf-8 -*-
"""更新 #mcdr 用法提示：不再要求把 KeleBot 设为 admin（改用在线玩家名）。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))

# 把用法整段合并成一个 key（避免拼接泄露）
zh["mcdr.usage"] = ("用法：#mcdr <命令>\n"
                    "示例：#mcdr !!MCDR reload\n"
                    "      #mcdr !!qb make 备份\n"
                    "（以在线玩家名义执行，无需给机器人授权）")
en["mcdr.usage"] = ("Usage: #mcdr <command>\n"
                    "Example: #mcdr !!MCDR reload\n"
                    "         #mcdr !!qb make backup\n"
                    " (runs as an online player; no bot permission needed)")

for n, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + n, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang keys added")

# 代码：无参数时直接用整段
p = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(p, encoding="utf-8").read()
old = '''            reply.accept(Lang.t("k.60d3f3cf4a")
                    + Lang.t("k.fe50c4fe8a")
                    + Lang.t("k.43ea8d83be")
                    + Lang.t("k.169944091f") 
                    + config.getString("mcdr.executor_name", "KeleBot") + Lang.t("k.6f080f2f3e"));'''
new = '''            reply.accept(Lang.t("mcdr.usage"));'''
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("code updated")
else:
    print("MISS code anchor")
