# -*- coding: utf-8 -*-
"""批次 2 接线：活跃白名单 + 更新检查 + 延迟离开通知（player_notice_cooldown）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

CS = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
MAIN = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"


def edit(path, rules):
    t = io.open(path, encoding="utf-8").read()
    orig = t
    for old, new, why in rules:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != orig:
        io.open(path, "w", encoding="utf-8", newline="\n").write(t)
        print("  written:", path.split("\\")[-1])


# ================= CommandSystem =================
edit(CS, [
    # 字段
    ("""    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;""",
     """    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;
    /** 活跃白名单。 */
    private com.kele.serverlink.system.ActiveWhiteList activeWhiteList;

    /** 注入活跃白名单。 */
    public void setActiveWhiteList(com.kele.serverlink.system.ActiveWhiteList w) {
        this.activeWhiteList = w;
    }""", "fields"),

    # 分发
    ("""            case "未绑定":
            case "unbound":
                return handleUnbound(ctx, reply);""",
     """            case "未绑定":
            case "unbound":
                return handleUnbound(ctx, reply);
            case "活跃白名单":
            case "activewhitelist":
                if (activeWhiteList == null) {
                    reply.accept("活跃白名单未初始化。");
                    return true;
                }
                if (!ctx.isAdmin) {
                    reply.accept("仅管理员可管理活跃白名单。");
                    return true;
                }
                reply.accept(activeWhiteList.handleCommand(args));
                return true;
            case "检查更新":
            case "update":
                reply.accept(new com.kele.serverlink.system.UpdateChecker().check().message());
                return true;""", "dispatch"),

    # 帮助
    ('''                p + "未绑定                   在线未绑定玩家",''',
     '''                p + "未绑定                   在线未绑定玩家",
                p + "活跃白名单 添加|删除|列表  标记活跃玩家",''', "help"),
])

# ================= 主类 =================
edit(MAIN, [
    # import
    ("import com.kele.serverlink.system.Announcer;",
     "import com.kele.serverlink.system.ActiveWhiteList;\n"
     "import com.kele.serverlink.system.Announcer;", "import"),

    # 字段
    ("""    /** 绑定提醒的限频记录（userId → 上次提示时间）。 */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();""",
     """    /** 绑定提醒的限频记录（userId → 上次提示时间）。 */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 活跃白名单。 */
    private ActiveWhiteList activeWhiteList;
    /** 离开时间记录（用于延迟离开播报与防重连刷屏）。 */
    private final java.util.Map<String, Long> leaveAt =
            new java.util.concurrent.ConcurrentHashMap<>();""", "fields"),

    # initBound 里初始化
    ("""        playerStats = new PlayerStats(dataDir.resolve("stats.json"));
        playerStats.load();""",
     """        playerStats = new PlayerStats(dataDir.resolve("stats.json"));
        playerStats.load();

        activeWhiteList = new ActiveWhiteList(dataDir.resolve("active_whitelist.json"));
        activeWhiteList.load();""", "init active whitelist"),

    # 注入 CommandSystem
    ("""        if (startupCommands != null) {
            commandSystem.setStartupCommands(startupCommands);
        }""",
     """        if (startupCommands != null) {
            commandSystem.setStartupCommands(startupCommands);
        }
        if (activeWhiteList != null) {
            commandSystem.setActiveWhiteList(activeWhiteList);
        }""", "inject active whitelist"),

    # onPlayerLogin：冷却期内重连不播报
    ("""        String onlineName = player.getGameProfile().getName();
        loginTimes.put(onlineName, System.currentTimeMillis());
        if (!config.getBoolean("connector.minecraft.player_join_notice", true)) {
            return;
        }""",
     """        String onlineName = player.getGameProfile().getName();
        loginTimes.put(onlineName, System.currentTimeMillis());
        // 冷却期内的「离开→立刻重进」不播报加入（原版 player_notice 语义：
        // 重连/闪退会刷出一串加入/离开，冷却用来压掉噪音）；同时取消待发的
        // 延迟离开播报 —— 玩家已经回来了，不该再报他离开
        long joinCooldownMs = config.getInt("connector.minecraft.player_notice_cooldown", 0) * 1000L;
        if (joinCooldownMs > 0) {
            Long leftAt = leaveAt.remove(onlineName);
            if (leftAt != null && System.currentTimeMillis() - leftAt < joinCooldownMs) {
                return;
            }
        }
        if (!config.getBoolean("connector.minecraft.player_join_notice", true)) {
            return;
        }""", "login cooldown"),

    # onPlayerLogout：延迟播报
    ("""        String msg = "[" + name + " 离开游戏]";
        for (String groupId : noticeGroupIds()) {
            sendToGroup(groupId, msg);
        }
    }""",
     """        long leaveCooldownMs = config.getInt("connector.minecraft.player_notice_cooldown", 0) * 1000L;
        if (leaveCooldownMs > 0) {
            // 延迟播报：冷却结束后玩家没回来才发（避免重连刷屏）
            leaveAt.put(name, System.currentTimeMillis());
            java.util.concurrent.ScheduledExecutorService scheduler = voteScheduler;
            Runnable announce = () -> {
                if (leaveAt.remove(name) != null) {
                    for (String groupId : noticeGroupIds()) {
                        sendToGroup(groupId, "[" + name + " 离开游戏]");
                    }
                }
            };
            if (scheduler != null) {
                try {
                    scheduler.schedule(announce, leaveCooldownMs,
                            java.util.concurrent.TimeUnit.MILLISECONDS);
                    return;
                } catch (Exception e) {
                    LOGGER.warn("[Kele] 延迟离开播报调度失败，改为立即播报: {}", e.toString());
                }
            }
            leaveAt.remove(name);
        }
        String msg = "[" + name + " 离开游戏]";
        for (String groupId : noticeGroupIds()) {
            sendToGroup(groupId, msg);
        }
    }""", "logout delayed"),
])
