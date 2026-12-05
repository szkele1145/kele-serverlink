# -*- coding: utf-8 -*-
"""批次 1 主类接线：启动指令 + exclude_ids 过滤 + 绑定提醒。"""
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


# ---------- import ----------
rep("import com.kele.serverlink.system.Announcer;",
    "import com.kele.serverlink.system.Announcer;\n"
    "import com.kele.serverlink.system.ConfigChecker;\n"
    "import com.kele.serverlink.system.StartupCommands;",
    "imports")

# ---------- 字段 ----------
rep("""    /** 定时广播 + 卡顿告警（共用同一秒级调度）。 */
    private Announcer announcer;""",
    """    /** 定时广播 + 卡顿告警（共用同一秒级调度）。 */
    private Announcer announcer;
    /** 启动指令（开服执行 / 手动执行）。 */
    private StartupCommands startupCommands;
    /** 绑定提醒的限频记录（userId → 上次提示时间）。 */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();""",
    "fields")

# ---------- initVote 里初始化启动指令 + 执行 ----------
rep("""        // 定时广播 + 卡顿告警：与投票共用这条秒级调度（少开线程）
        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);""",
    """        // 定时广播 + 卡顿告警：与投票共用这条秒级调度（少开线程）
        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);

        // 启动指令：初始化后立即执行一次（原版语义：开服自动跑）
        startupCommands = new StartupCommands(config, () -> serverInstance, () -> commandExecutor);
        if (startupCommands.enabled()) {
            try {
                LOGGER.info("[Kele] 执行启动指令：{}", startupCommands.executeAll());
            } catch (Exception e) {
                LOGGER.error("[Kele] 启动指令执行异常: {}", e.toString());
            }
        }""",
    "startup init")

# ---------- 注入 CommandSystem ----------
rep("""        if (playerStats != null) {
            commandSystem.setPlayerStats(playerStats);
        }""",
    """        if (playerStats != null) {
            commandSystem.setPlayerStats(playerStats);
        }
        if (startupCommands != null) {
            commandSystem.setStartupCommands(startupCommands);
        }""",
    "inject startup")

rep("""        if (voteSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }""",
    """        if (voteSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }
        commandSystem.setConfigChecker(new ConfigChecker(config));""",
    "inject configchecker")

# ---------- exclude_ids：handleQQMessage 最前面过滤 ----------
rep("""    /** 处理一条 QQ 消息（两种模式共用）。 */
    private void handleQQMessage(boolean isGroup, String groupId, String userId,
                                 String senderName, String plain, JsonObject raw) {
        String commandPrefix = config.getCommandPrefix();""",
    """    /** 处理一条 QQ 消息（两种模式共用）。 */
    private void handleQQMessage(boolean isGroup, String groupId, String userId,
                                 String senderName, String plain, JsonObject raw) {
        // ---- 排除用户（bound_notice.exclude_ids）----
        // 原版语义：这些用户（如 Q 群管家）的消息**完全忽略**，任何系统
        // 都不处理。必须放在最前面 —— 否则它们触发关键词/投票/绑定提醒。
        if (config.getIdList("system.bound_notice.exclude_ids").contains(userId)) {
            return;
        }
        String commandPrefix = config.getCommandPrefix();""",
    "exclude_ids")

# ---------- 绑定提醒 ----------
rep("""        // ---- 投票关键词（群内发起 / 表决 / 弃票）----""",
    """        // ---- 绑定提醒（bound_notice）----
        // 群成员发言但未绑定 → 提示一次（默认 10 分钟内不重复，防刷屏）。
        if (isGroup && config.getBoolean("system.bound_notice.enable", false)
                && boundSystem.findByAccount("QQ", userId) == null) {
            long now = System.currentTimeMillis();
            Long last = boundNoticeAt.get(userId);
            long cooldownMs = 10 * 60 * 1000L;
            if (last == null || now - last > cooldownMs) {
                boundNoticeAt.put(userId, now);
                sendToGroup(groupId, "你还没有绑定游戏账号。\\n"
                        + "发送「" + commandPrefix + "绑定 <游戏ID>」完成绑定"
                        + "（绑定后才能使用投票、白名单等功能）。");
            }
        }

        // ---- 投票关键词（群内发起 / 表决 / 弃票）----""",
    "bound notice")

if t != orig:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("main written")
else:
    print("NO CHANGE")
