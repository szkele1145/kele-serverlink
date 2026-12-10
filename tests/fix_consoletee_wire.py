# -*- coding: utf-8 -*-
"""主类重新接 ConsoleTee（与文件桥接并存）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t = io.open(P, encoding="utf-8").read()
o = t

anchor = '''        commandSystem.setMcdrBridgeFile(mcdrRoot
                .resolve("config").resolve("keleserverlink").resolve("mcdr_bridge.json"));'''
if anchor in t and "ConsoleTee.install" not in t:
    new = anchor + '''
        // ConsoleTee：捕获 QB 等插件用 say 输出到游戏的内容（JVM 内部 hook，
        // 面板给 stdout 加的 [Server] 前缀不影响）—— 与文件桥接并存
        com.kele.serverlink.mc.ConsoleTee.install();
        com.kele.serverlink.mc.ConsoleTee.setListener(
                line -> commandSystem.onConsoleLine(line));'''
    t = t.replace(anchor, new, 1)
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("skip (exists or anchor missing)")
