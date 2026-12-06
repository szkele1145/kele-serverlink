# -*- coding: utf-8 -*-
"""修复：#在线 未注册 + 未知命令静默无响应。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# 1) #在线 / #online 作为 #玩家列表 的别名
edit(r"command\CommandSystem.java", [
    ('''            case "玩家列表":
            case "玩家名单":
                return handlePlayerList(ctx, reply);''',
     '''            case "玩家列表":
            case "玩家名单":
            case "在线":
            case "在线玩家":
            case "online":
            case "list":
                return handlePlayerList(ctx, reply);''', "zaixian alias"),

    # help 里补上别名说明
    ('''                p + "玩家列表                 在线玩家",''',
     '''                p + "在线 / 玩家列表          在线玩家",''', "help alias"),
])

# 2) 未知命令不再静默
p = R + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
old = '''        CommandSystem.Context ctx = new CommandSystem.Context(isGroup, groupId, userId, displayName, admin);
        commandSystem.execute(command, ctx, text -> replyTo(ctx, text));'''
new = '''        CommandSystem.Context ctx = new CommandSystem.Context(isGroup, groupId, userId, displayName, admin);
        boolean handled = commandSystem.execute(command, ctx, text -> replyTo(ctx, text));
        if (!handled) {
            // 未识别的子命令必须给反馈：以前一律静默（execute 返回 false 没人看），
            // 用户打错一个字就完全没响应，很容易误判成「mod 挂了」。
            String sub = command == null ? "" : command.trim();
            if (sub.length() > 20) {
                sub = sub.substring(0, 20) + "…";
            }
            asyncReply(isGroup, groupId, userId,
                    "未知命令：" + config.getCommandPrefix() + sub + "\\n发 "
                            + config.getCommandPrefix() + "帮助 查看可用命令。");
        }'''
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: unknown command feedback")
else:
    print("  !! MISS: handleCommand caller anchor")

print("---- done ----")
