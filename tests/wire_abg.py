# -*- coding: utf-8 -*-
"""把 A/B/C/G 四项接进主类（一次性精确替换）。

A 定时广播 / B 卡顿告警 -> Announcer + 每秒调度
C 玩家统计 -> PlayerStats + 登录/登出/发言/死亡打点
G 撤回联动 -> onOneBotEvent 处理 notice/group_recall
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t = io.open(P, encoding="utf-8").read()
orig = t
def rep(old, new, why):
    global t
    if old not in t:
        print(f"  !! MISS: {why}")
        return
    t = t.replace(old, new, 1)
    print(f"  ok: {why}")

# ---------- import ----------
rep("import com.kele.serverlink.whitelist.WhitelistManager;",
    "import com.kele.serverlink.system.Announcer;\n"
    "import com.kele.serverlink.system.PlayerStats;\n"
    "import com.kele.serverlink.whitelist.WhitelistManager;",
    "imports")

# ---------- 字段 ----------
rep("""    /** 投票系统（关键词驱动 + 命令查看；结算由调度任务每秒推进）。 */
    private VoteSystem voteSystem;""",
    """    /** 投票系统（关键词驱动 + 命令查看；结算由调度任务每秒推进）。 */
    private VoteSystem voteSystem;
    /** 定时广播 + 卡顿告警（共用同一秒级调度）。 */
    private Announcer announcer;
    /** 玩家统计（在线时长 / 发言 / 死亡）。 */
    private PlayerStats playerStats;
    /** 在线开始时间（登出时结算时长）。 */
    private final java.util.Map<String, Long> loginTimes = new java.util.concurrent.ConcurrentHashMap<>();""",
    "fields")

# ---------- initBound 末尾初始化统计 ----------
rep("""        todoSystem = new TodoSystem(dataDir.resolve("todos.json"));
        todoSystem.load();""",
    """        todoSystem = new TodoSystem(dataDir.resolve("todos.json"));
        todoSystem.load();

        playerStats = new PlayerStats(dataDir.resolve("stats.json"));
        playerStats.load();""",
    "init PlayerStats")

# ---------- onPlayerLogin：统计放在通知开关之前 ----------
rep("""    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        ServerPlayer player = (ServerPlayer) event.getEntity();
        if (!config.getBoolean("connector.minecraft.player_join_notice", true)) {
            return;
        }""",
    """    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        ServerPlayer player = (ServerPlayer) event.getEntity();
        // **统计必须放在通知开关之前**：关掉进出播报不代表不记在线时长，
        // 否则排行榜的在线时长会漏掉所有关闭播报的服务器
        String onlineName = player.getGameProfile().getName();
        loginTimes.put(onlineName, System.currentTimeMillis());
        if (!config.getBoolean("connector.minecraft.player_join_notice", true)) {
            return;
        }""",
    "onPlayerLogin stats")

# ---------- onPlayerLogout：结算时长 ----------
rep("""    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        ServerPlayer player = (ServerPlayer) event.getEntity();
        if (!config.getBoolean("connector.minecraft.player_left_notice", true)) {
            return;
        }""",
    """    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        ServerPlayer player = (ServerPlayer) event.getEntity();
        // 结算在线时长（同样在通知开关之前）
        String offlineName = player.getGameProfile().getName();
        Long startAt = loginTimes.remove(offlineName);
        if (startAt != null && playerStats != null) {
            long seconds = (System.currentTimeMillis() - startAt) / 1000L;
            if (seconds > 0) {
                playerStats.addOnlineSeconds(offlineName, seconds);
            }
        }
        if (!config.getBoolean("connector.minecraft.player_left_notice", true)) {
            return;
        }""",
    "onPlayerLogout stats")

# ---------- onServerChat：发言 +1 ----------
rep("""        String senderName = player.getGameProfile().getName();
        // 消息模板（connector.QQ.chat_templates）：按权重随机选一条渲染。""",
    """        String senderName = player.getGameProfile().getName();
        if (playerStats != null) {
            playerStats.incMessages(senderName);
        }
        // 消息模板（connector.QQ.chat_templates）：按权重随机选一条渲染。""",
    "onServerChat stats")

# ---------- onLivingDeath：死亡 +1 ----------
rep("""        String name = player.getGameProfile().getName();
        if (isBotPlayer(name)) {
            return;
        }
        gameEventBroadcaster.onDeath(event);""",
    """        String name = player.getGameProfile().getName();
        if (playerStats != null) {
            playerStats.incDeaths(name);
        }
        if (isBotPlayer(name)) {
            return;
        }
        gameEventBroadcaster.onDeath(event);""",
    "onLivingDeath stats")

# ---------- onOneBotEvent：notice 分支 ----------
rep("""        if ("message_sent".equals(postType)) {
            return;
        }
        if (!"message".equals(postType)) {
            return;
        }""",
    """        if ("message_sent".equals(postType)) {
            return;
        }
        // 群消息撤回（notice/group_recall）：注入 MC 提示。
        // OneBot 撤回事件只带 message_id，不含原文 —— 所以只能提示
        // 「有人撤回了一条消息」，无法回显内容（协议限制，非实现取舍）。
        // 官方 ws 模式没有撤回事件，该能力仅 onebot 模式可用。
        if ("notice".equals(postType)) {
            handleOneBotNotice(raw);
            return;
        }
        if (!"message".equals(postType)) {
            return;
        }""",
    "onOneBotEvent notice")

# ---------- 新增 handleOneBotNotice 方法（放在 onOneBotEvent 之前） ----------
rep("""    /** onebot 模式事件。 */
    private void onOneBotEvent(String postType, String eventType, JsonObject raw) {""",
    """    /**
     * OneBot notice 事件（目前处理群消息撤回）。
     *
     * <p>撤回事件字段：{@code notice_type=group_recall}、{@code group_id}、
     * {@code user_id}（撤回者）、{@code operator_id}、{@code message_id}。
     * 协议**不带原消息内容**，所以只能提示有人撤回。
     */
    private void handleOneBotNotice(JsonObject raw) {
        if (!config.getBoolean("connector.QQ.others.recall_notice", true)) {
            return;
        }
        String noticeType = str(raw, "notice_type", "");
        if (!"group_recall".equals(noticeType)) {
            return;
        }
        String groupId = str(raw, "group_id", "");
        if (!shouldAcceptGroupMessage(groupId)) {
            return;
        }
        if (!config.getBoolean("connector.minecraft.enable", true)
                || !config.getBoolean("connector.minecraft.native_chat.enable", true)) {
            return;
        }
        String userId = str(raw, "user_id", "");
        String who = userId.isEmpty() ? "群成员" : ("QQ " + userId);
        ChatInjector.inject(ChatInjector.buildComponent(
                groupId, false, "系统", who + " 撤回了一条消息", ""));
    }

    /** onebot 模式事件。 */
    private void onOneBotEvent(String postType, String eventType, JsonObject raw) {""",
    "handleOneBotNotice")

# ---------- initVote：广播/告警接入同一调度 ----------
rep("""        LOGGER.info("[Kele] 投票系统已初始化");""",
    """        // 定时广播 + 卡顿告警：与投票共用这条秒级调度（少开线程）
        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);
        LOGGER.info("[Kele] 投票系统已初始化");""",
    "init Announcer")

rep("""        voteScheduler.scheduleWithFixedDelay(() -> {
            try {
                for (String msg : voteSystem.tick()) {
                    broadcastNotice(msg);
                }
            } catch (Exception e) {
                LOGGER.error("[投票] 结算异常: {}", e.toString());
            }
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);""",
    """        voteScheduler.scheduleWithFixedDelay(() -> {
            try {
                for (String msg : voteSystem.tick()) {
                    broadcastNotice(msg);
                }
            } catch (Exception e) {
                LOGGER.error("[投票] 结算异常: {}", e.toString());
            }
            try {
                if (announcer != null) {
                    announcer.tick();
                }
            } catch (Exception e) {
                LOGGER.error("[广播/告警] 推进异常: {}", e.toString());
            }
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);""",
    "scheduler merge")

# ---------- reloadAll：重载广播配置 ----------
rep("""        if (voteSystem != null) {
            voteSystem.reload();
        }""",
    """        if (voteSystem != null) {
            voteSystem.reload();
        }
        if (announcer != null) {
            announcer.reload();
        }""",
    "reload announcer")

if t != orig:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("\nwritten")
else:
    print("\nNO CHANGE")
