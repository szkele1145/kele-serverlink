# -*- coding: utf-8 -*-
"""#状态 加一行桥接状态，便于确认连通性检测是否工作。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
L = BASE + r"\mod\src\main\resources\keleserverlink\lang"
zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
zh["status.mcdr.bridge"] = "· MCDR 桥接：{0}"
en["status.mcdr.bridge"] = "· MCDR bridge: {0}"
zh["status.mcdr.online"] = "已连通"
en["status.mcdr.online"] = "online"
zh["status.mcdr.offline"] = "未连通（#mcdr 不可用）"
en["status.mcdr.offline"] = "offline (#mcdr unavailable)"
for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang added")

# handleStatus 加一行
P = BASE + r"\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
anchor = '''        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());'''
add = anchor + '''
        // MCDR 桥接连通状态（便于确认 #检查更新/#mcdr 的引导依据）
        sb.append("\\n").append(Lang.t("status.mcdr.bridge",
                bridgeReady() ? Lang.t("status.mcdr.online")
                        : Lang.t("status.mcdr.offline")));'''
if anchor in t and "status.mcdr.bridge" not in t:
    t = t.replace(anchor, add, 1)
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("code updated")
else:
    print("skip (already or anchor missing)")
