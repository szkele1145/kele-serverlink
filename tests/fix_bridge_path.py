# -*- coding: utf-8 -*-
"""统一桥接文件路径：mod 与插件都用 <MCDR根>/config/keleserverlink/mcdr_bridge.json。

之前 mod 用 serverDir/config/...（server/ 下），插件用 MCDR根/config/...，
差一层 → 握手永远检测不到（用户实测 #状态 显示未连通，
但插件日志显示桥接已加载）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''        // #mcdr 走文件桥接（config/keleserverlink/mcdr_bridge.json）——
        // 不占用端口，不依赖控制台输出捕获（面板给 stdout 加前缀会破坏解析）
        commandSystem.setMcdrBridgeFile(serverInstance.getServerDirectory()
                .resolve("config").resolve("keleserverlink").resolve("mcdr_bridge.json"));'''
new = '''        // #mcdr 走文件桥接（不占用端口）——
        // **路径必须与 MCDR 插件一致**：插件在 <MCDR根>/config/keleserverlink/，
        // 而 serverDir 是 MCDR 的 working_directory（server/），所以要往上一级。
        // 之前用 serverDir/config/... 差一层 → 握手永远检测不到（真机踩过）。
        java.nio.file.Path srvDir = serverInstance.getServerDirectory().toAbsolutePath().normalize();
        java.nio.file.Path mcdrRoot = srvDir.getParent() == null ? srvDir : srvDir.getParent();
        commandSystem.setMcdrBridgeFile(mcdrRoot
                .resolve("config").resolve("keleserverlink").resolve("mcdr_bridge.json"));'''
assert old in t, "anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
