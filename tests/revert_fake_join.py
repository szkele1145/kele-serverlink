# -*- coding: utf-8 -*-
"""回退伪造 join/leave（无效：QB 查 MC 真实玩家表，假玩家进不去）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t

start = t.find("        // **没有在线玩家时**（用户人在外地、服务器空着）：execName 还是")
end = t.find("        reply.accept(Lang.t(\"k.8cbdf774bb\") + cmd);", start)
assert start > 0 and end > start, "anchor"

new = '''        // 伪造 stdout 行让 MCDR 执行命令（真机验证有效）：
        //   格式必须带 [minecraft/MinecraftServer] 段，且用真实在线玩家名
        //   （QB 等插件检查 MC 真实玩家表，机器人名会被拒）
        // 无人在线时 MCDR 命令无法执行 —— 回档请用 mod 自带的 #备份/#回档
        com.kele.serverlink.mc.ConsoleTee.rawOut()
                .println("[" + time + "] [Server thread/INFO] [minecraft/MinecraftServer]: <"
                        + execName + "> " + cmd);
'''
t = t[:start] + new + t[end:]

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
