# -*- coding: utf-8 -*-
"""清理 ConsoleTee 残留（桥接方案不再抓 stdout）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

# 1) CommandSystem: 删 startMcdrCapture 调用
p = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(p, encoding="utf-8").read()
t = t.replace('''        // **结果回传（控制台捕获）**：mod 重定向了 System.out，MCDR 及
        // 所有插件的输出都会流经 ConsoleTee。命令发出后开 10 秒捕获窗，
        // 期间的控制台输出发回发起群 —— 通用方案，任何插件无需适配。
        startMcdrCapture(ctx.groupId);
''', '')
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("  ok: startMcdrCapture removed")

# 2) 主类：删 ConsoleTee 安装（桥接不需要）
p2 = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t2 = io.open(p2, encoding="utf-8").read()
old = '''        // **控制台输出接管**：MCDR 及所有插件的输出流经 ConsoleTee，
        // #mcdr 命令执行后的输出发回发起群（通用方案，插件无需适配）
        com.kele.serverlink.mc.ConsoleTee.install();
        com.kele.serverlink.mc.ConsoleTee.setListener(
                line -> commandSystem.onConsoleLine(line));'''
if old in t2:
    t2 = t2.replace(old, '''        // #mcdr 走文件桥接（config/keleserverlink/mcdr_bridge.json）——
        // 不占用端口，不依赖控制台输出捕获（面板给 stdout 加前缀会破坏解析）
        commandSystem.setMcdrBridgeFile(serverInstance.getServerDirectory()
                .resolve("config").resolve("keleserverlink").resolve("mcdr_bridge.json"));''', 1)
    print("  ok: main switched to bridge file")
else:
    print("  !! MISS main ConsoleTee block")
io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
