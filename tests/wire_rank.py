# -*- coding: utf-8 -*-
"""加 #排行 命令（C）+ 注入 playerStats。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

# ---------------- CommandSystem ----------------
p = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(p, encoding="utf-8").read()
orig = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段 + setter
rep("""    /** 投票系统（可为 null —— 未初始化时命令给出提示）。 */
    private com.kele.serverlink.vote.VoteSystem voteSystem;""",
    """    /** 投票系统（可为 null —— 未初始化时命令给出提示）。 */
    private com.kele.serverlink.vote.VoteSystem voteSystem;
    /** 玩家统计（排行榜数据源）。 */
    private com.kele.serverlink.system.PlayerStats playerStats;

    /** 注入玩家统计。 */
    public void setPlayerStats(com.kele.serverlink.system.PlayerStats stats) {
        this.playerStats = stats;
    }""", "fields")

# 2) 分发
rep("""            case "投票":
            case "vote":""",
    """            case "排行":
            case "排行榜":
            case "rank":
                return handleRank(args, ctx, reply);
            case "投票":
            case "vote":""", "dispatch")

# 3) 实现
HANDLE = '''    /**
     * 排行榜：{@code #排行 [在线|发言|死亡]}，默认在线时长。
     *
     * <p>数据来自 {@link com.kele.serverlink.system.PlayerStats}（登录/登出/
     * 聊天/死亡事件实时累计）；只展示有记录的前 10 名。
     */
    private boolean handleRank(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (playerStats == null) {
            reply.accept("统计系统未初始化。");
            return true;
        }
        com.kele.serverlink.system.PlayerStats.Field field =
                com.kele.serverlink.system.PlayerStats.Field.ONLINE;
        String arg = args == null ? "" : args.trim();
        if (arg.startsWith("发言") || arg.equalsIgnoreCase("msg")) {
            field = com.kele.serverlink.system.PlayerStats.Field.MESSAGES;
        } else if (arg.startsWith("死亡") || arg.equalsIgnoreCase("death")) {
            field = com.kele.serverlink.system.PlayerStats.Field.DEATHS;
        } else if (arg.startsWith("在线") || arg.equalsIgnoreCase("online")) {
            field = com.kele.serverlink.system.PlayerStats.Field.ONLINE;
        } else if (!arg.isEmpty()) {
            reply.accept("用法：#排行 [在线|发言|死亡]");
            return true;
        }
        java.util.List<java.util.Map.Entry<String, com.kele.serverlink.system.PlayerStats.Entry>> top =
                playerStats.top(field, 10);
        if (top.isEmpty()) {
            reply.accept("还没有统计数据（有人进服/发言后才会记录）。");
            return true;
        }
        StringBuilder sb = new StringBuilder("排行榜 · ").append(field.label())
                .append("（前 ").append(top.size()).append(" 名）\\n");
        int i = 1;
        for (java.util.Map.Entry<String, com.kele.serverlink.system.PlayerStats.Entry> e : top) {
            sb.append(i++).append(". ").append(e.getKey()).append("  ");
            switch (field) {
                case ONLINE -> sb.append(formatDuration(e.getValue().onlineSeconds));
                case MESSAGES -> sb.append(e.getValue().messages).append(" 条");
                case DEATHS -> sb.append(e.getValue().deaths).append(" 次");
            }
            sb.append('\\n');
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 秒 → 人类可读时长。 */
    private static String formatDuration(long seconds) {
        if (seconds < 60) {
            return seconds + " 秒";
        }
        long m = seconds / 60;
        if (m < 60) {
            return m + " 分钟";
        }
        long h = m / 60;
        long rm = m % 60;
        if (h < 24) {
            return rm == 0 ? (h + " 小时") : (h + " 小时 " + rm + " 分钟");
        }
        long d = h / 24;
        long rh = h % 24;
        return rh == 0 ? (d + " 天") : (d + " 天 " + rh + " 小时");
    }

    /** TPS 查询。 */'''

rep("""    /** TPS 查询。 */""", HANDLE, "handleRank")

# 4) 帮助
rep('''                p + "投票 列表|类型|删除     群投票（发关键词发起与表决）",''',
    '''                p + "投票 列表|类型|删除     群投票（发关键词发起与表决）",
                p + "排行 在线|发言|死亡     玩家排行榜",''', "help")

if t != orig:
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("CommandSystem written")
else:
    print("CommandSystem NO CHANGE")

# ---------------- 主类注入 ----------------
p2 = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t2 = io.open(p2, encoding="utf-8").read()
old5 = """        if (voteSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }"""
new5 = """        if (voteSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }
        if (playerStats != null) {
            commandSystem.setPlayerStats(playerStats);
        }"""
if old5 in t2:
    t2 = t2.replace(old5, new5, 1)
    io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
    print("main inject ok")
else:
    print("main inject MISS")
