# -*- coding: utf-8 -*-
"""主类：创建向导、注入、拦截会话输入。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段
rep("""    /** 群显示名（group_names.json，由 #设置群名 维护）。""",
    """    /** 添加定时广播的交互向导（群内多步问答）。 */
    private com.kele.serverlink.system.AnnounceWizard announceWizard;

    /** 群显示名（group_names.json，由 #设置群名 维护）。""", "wizard field")

# 2) 创建 announcer 后设置存储文件 + 创建向导
rep("""        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);""",
    """        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);
        // 群内添加的条目存独立 json（写 config.yml 会抹掉用户注释）
        announcer.setItemsFile(dataDir.resolve("announce_items.json"));
        announceWizard = new com.kele.serverlink.system.AnnounceWizard(announcer);""",
    "announcer file + wizard")

# 3) 注入 CommandSystem
rep("""        commandSystem.setAnnouncer(announcer);""",
    """        commandSystem.setAnnouncer(announcer);
        commandSystem.setAnnounceWizard(announceWizard);""", "inject wizard")

# 4) handleQQMessage 拦截会话输入
rep("""        String commandProbe = stripLeadingMention(plain);
        boolean isCommand = commandProbe.startsWith(commandPrefix);""",
    """        String commandProbe = stripLeadingMention(plain);
        boolean isCommand = commandProbe.startsWith(commandPrefix);

        // ---- 交互向导会话 ----
        // 管理员在 #广播 添加 的多步问答中，发的任何文本都当作向导输入，
        // **不转发进游戏**（否则会出现「2」「20:00」「周末活动」这类幽灵消息）。
        // 放在命令判定之前：向导里也允许发 #取消 之类走正常命令？
        // 不允许 —— 向导自己识别「9 / 取消 / 退出」。
        if (isGroup && announceWizard != null && commandSystem != null
                && announceWizard.inSession(groupId, userId)
                && commandSystem.isAdmin(userId, groupId)) {
            String wizardReply = announceWizard.input(groupId, userId, commandProbe);
            if (wizardReply != null) {
                asyncReply(true, groupId, userId, wizardReply);
                return;
            }
        }""", "wizard intercept")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
