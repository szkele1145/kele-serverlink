# -*- coding: utf-8 -*-
"""把 #mcdr 的 join→命令→leave 三步改成异步串行（不阻塞 QQ 事件线程）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t

start = t.find("        // **没有在线玩家时**（用户人在外地、服务器空着）：execName 还是")
end = t.find("        reply.accept(Lang.t(\"k.8cbdf774bb\") + cmd);", start)
assert start > 0 and end > start, "anchor"

new = '''        // **没有在线玩家时**（用户人在外地、服务器空着）：execName 还是
        // executor_name（如 KeleBot），MCDR 认为他离线 → QB 这类插件检查
        // 「玩家是否在线」会拒绝回档命令。先伪造一条玩家加入日志让 MCDR
        // 把他加进在线列表，命令执行完再伪造离开行清理。
        // （已用真 MCDR 2.16 ForgeHandler 验证 join 行能解析出 player）
        final String fName = execName;
        final String fCmd = cmd;
        final String fTime = time;
        boolean needFakeJoin = server != null && com.kele.serverlink.mc.ServerQuery
                .onlinePlayers(server).isEmpty();
        final boolean fNeedJoin = needFakeJoin;
        // 异步串行输出，避免阻塞 QQ 事件线程：join → (150ms) → cmd → (2s) → leave
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                if (fNeedJoin) {
                    com.kele.serverlink.mc.ConsoleTee.rawOut().println(
                            "[" + fTime + "] [Server thread/INFO] [minecraft/MinecraftServer]: "
                                    + fName + "[/127.0.0.1:25565] logged in with entity id 9999 at (0.0, 64.0, 0.0)");
                    Thread.sleep(150);
                }
                com.kele.serverlink.mc.ConsoleTee.rawOut().println(
                        "[" + fTime + "] [Server thread/INFO] [minecraft/MinecraftServer]: <"
                                + fName + "> " + fCmd);
                if (fNeedJoin) {
                    Thread.sleep(2000);
                    String t2 = java.time.LocalTime.now()
                            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
                    com.kele.serverlink.mc.ConsoleTee.rawOut().println(
                            "[" + t2 + "] [Server thread/INFO] [minecraft/MinecraftServer]: "
                                    + fName + " left the game");
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        });
'''
t = t[:start] + new + t[end:]

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
