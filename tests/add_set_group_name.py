# -*- coding: utf-8 -*-
"""接入 #设置群名 命令。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段 + setter
rep("""    private com.kele.serverlink.system.KeyWordSystem keyWordSystem;""",
    """    private com.kele.serverlink.system.KeyWordSystem keyWordSystem;
    /** 群显示名（group_names.json）。 */
    private com.kele.serverlink.system.GroupNames groupNames;""", "field")

rep("""    /** 设置关键词系统。 */""",
    """    /** 设置群名存储。 */
    public void setGroupNames(com.kele.serverlink.system.GroupNames names) {
        this.groupNames = names;
    }

    /** 设置关键词系统。 */""", "setter")

# 2) switch 里加 case（挂在 klsl 后面）
rep("""            case "klsl":
            case "项目信息":
                reply.accept(projectInfoText());
                return true;""",
    """            case "klsl":
            case "项目信息":
                reply.accept(projectInfoText());
                return true;
            case "设置群名":
            case "群名":
                return handleSetGroupName(args, ctx, reply);""", "switch case")

# 3) handler 实现（放在 handleBind 之前）
rep("""    private boolean handleBind(String args, Context ctx, java.util.function.Consumer<String> reply) {""",
    """    /**
     * {@code #设置群名 <名字>} —— 设置当前群在游戏内的显示名。
     *
     * <p>为什么要这个命令：官方模式下群号是虚拟的（400xxxxxx），既不好看
     * 也容易被误认成真实群号（用户反馈「群号非常假」）；而 {@code config.yml}
     * 里的 custom_group_name 要用户自己查出那个虚拟号才能配。
     * 这里直接在群里设置，存 {@code group_names.json}（不碰 config.yml，
     * 不会抹掉手写注释）。
     *
     * <p>{@code #设置群名 清除} 恢复默认。
     */
    private boolean handleSetGroupName(String args, Context ctx,
                                       java.util.function.Consumer<String> reply) {
        if (!ctx.isGroup) {
            reply.accept("这个命令只能在群里用。");
            return true;
        }
        if (groupNames == null) {
            reply.accept("群名存储未初始化。");
            return true;
        }
        if (!isAdmin(ctx)) {
            reply.accept("只有管理员能改群名。");
            return true;
        }
        String name = args == null ? "" : args.trim();
        if (name.isEmpty()) {
            String cur = groupNames.get(ctx.groupId);
            reply.accept("当前群名：" + (cur == null ? "(未设置，显示为 QQ)" : cur)
                    + "\\n用法：#设置群名 <名字> ／ #设置群名 清除");
            return true;
        }
        if ("清除".equals(name) || "clear".equalsIgnoreCase(name) || "reset".equalsIgnoreCase(name)) {
            groupNames.set(ctx.groupId, null);
            reply.accept("已清除群名（游戏内将显示为 QQ）。");
            return true;
        }
        if (name.length() > 32) {
            reply.accept("群名太长（最多 32 个字符）。");
            return true;
        }
        groupNames.set(ctx.groupId, name);
        reply.accept("群名已设为「" + name + "」，游戏内将显示 [" + name + "]");
        return true;
    }

    private boolean handleBind(String args, Context ctx, java.util.function.Consumer<String> reply) {""",
    "handler")

# 4) help 里加一行（挂在 klsl 那行后面）
rep("""                p + "klsl                     项目信息 / 仓库 / 免责声明",""",
    """                p + "klsl                     项目信息 / 仓库 / 免责声明",
                p + "设置群名 <名字>          设置本群在游戏内的显示名",""", "help line")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
