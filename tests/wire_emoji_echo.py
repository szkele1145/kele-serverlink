# -*- coding: utf-8 -*-
"""接入表情映射（face → 描述）+ 控制台回显（show_message_in_console）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t = io.open(P, encoding="utf-8").read()
orig = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# ---- face 段用表情表 ----
old_face = '''                case "face":
                    sb.append("[\u8868\u60c5]");
                    break;'''
new_face = '''                case "face": {
                    // QQ 表情是图片，游戏里看不到 —— 转成中文描述（原版
                    // qq_emoji_map 的等价实现）。未知表情码降级为通用标记。
                    String emoji = com.kele.serverlink.util.QQEmoji.describe(s.getFaceId());
                    sb.append(emoji == null ? "[\u8868\u60c5]" : emoji);
                    break;
                }'''
rep(old_face, new_face, "face mapping")

# ---- 控制台回显：handleQQMessage 里（对应原版 echo / show_message_in_console）----
old_console = '''        String commandPrefix = config.getCommandPrefix();
        boolean isCommand = plain.startsWith(commandPrefix);'''
new_console = '''        String commandPrefix = config.getCommandPrefix();
        boolean isCommand = plain.startsWith(commandPrefix);

        // 控制台回显（原版 show_message_in_console / echo 系统的等价能力）：
        // 单 mod 没有「其他连接器」可转发，把 QQ 消息打到服务器控制台，
        // 让服主在终端就能看到群聊，不必切窗口
        if (config.getBoolean("Kele.show_message_in_console", false)) {
            String where = isGroup ? ("群 " + groupId) : "私聊";
            LOGGER.info("[QQ\u6d88\u606f] {} {}: {}", where, senderName, plain);
        }'''
rep(old_console, new_console, "console echo")

if t != orig:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
