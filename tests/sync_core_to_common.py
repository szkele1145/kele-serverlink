# -*- coding: utf-8 -*-
"""把 common26/ 的多通道改造（v1.0.4）同步到 common/ 的 ServerLinkCore。

common/ 对应 MC 1.20.1 / 1.21.1 —— 与 common26/ 的 MC API 部分不同，
本脚本只做**平台无关**的插入：网关管理、多平台消息路由、TG/DC 启动。
"""
import sys

BASE = r'F:\vibe coding工程\gugubot-qq-ws'
CORE = BASE + r'\common\src\main\java\com\kele\serverlink\core\ServerLinkCore.java'

with open(CORE, encoding='utf-8') as f:
    src = f.read()

changes = []


def rep(old, new, label):
    global src
    if old not in src:
        print(f'  WARN not found: {label}')
        return False
    src = src.replace(old, new, 1)
    changes.append(label)
    return True


# ---- 1) 字段：manager + TG/DC 网关 ----
rep("""    private QQGateway gateway;
""",
    """    private QQGateway gateway;

    /**
     * 多通道网关管理器（v1.0.4）。
     *
     * <p>QQ / Telegram / Discord 可同时开启；上层逻辑只认 manager，
     * 保证平台间行为一致（与「QQ 两模式共用一个门面」同一设计思路）。
     */
    private final com.kele.serverlink.gateway.ChatGatewayManager gatewayManager =
            new com.kele.serverlink.gateway.ChatGatewayManager();

    /** Telegram 网关实例（启用时非空）。 */
    private com.kele.serverlink.telegram.TelegramGateway telegramGateway;
    /** Discord 网关实例（启用时非空）。 */
    private com.kele.serverlink.discord.DiscordGateway discordGateway;
    /** 上次生效的 TG token。 */
    private String lastTelegramToken = "";
    /** 上次生效的 TG 代理。 */
    private String lastTelegramProxy = "";
    /** 上次生效的 DC token。 */
    private String lastDiscordToken = "";
    /** 上次生效的 DC 代理。 */
    private String lastDiscordProxy = "";
    /** 最近一次收到消息的会话（组合标识 平台:id）。 */
    private volatile String lastActiveSessionId = "";
""", 'fields')

# ---- 2) 启动：startExtraPlatforms ----
rep("""    /** 按配置启动连接器。 */
    private void startConnector() {
        startConnector(null);
    }
""",
    """    /** 按配置启动连接器。 */
    private void startConnector() {
        startConnector(null);
    }

    // ==================================================================
    // 多通道（v1.0.4）：Telegram / Discord
    // ==================================================================

    /** 启动/刷新非 QQ 平台（Telegram / Discord）。 */
    private void startExtraPlatforms() {
        startTelegram();
        startDiscord();
        loadPlatformTargets();
    }

    /** 启动 Telegram 通道。 */
    private void startTelegram() {
        boolean enabled = config.getBoolean("connector.Telegram.enable", false);
        String token = config.getString("connector.Telegram.token", "").trim();
        if (!enabled) {
            if (telegramGateway != null) {
                telegramGateway.stop();
                telegramGateway = null;
                gatewayManager.unregister(com.kele.serverlink.telegram.TelegramGateway.PLATFORM);
                LOGGER.info("[TG] 已关闭（enable=false）");
            }
            return;
        }
        if (token.isEmpty()) {
            LOGGER.error("[TG] connector.Telegram.enable=true 但未配置 token，跳过");
            return;
        }
        if (telegramGateway != null
                && token.equals(lastTelegramToken)
                && config.getString("connector.Telegram.proxy", "").equals(lastTelegramProxy)) {
            return;
        }
        if (telegramGateway != null) {
            telegramGateway.stop();
        }
        lastTelegramToken = token;
        lastTelegramProxy = config.getString("connector.Telegram.proxy", "");
        boolean recvPrivate = config.getBoolean("connector.Telegram.receive_private", true);
        int pollTimeout = config.getInt("connector.Telegram.poll_timeout", 30);
        com.kele.serverlink.telegram.TelegramApi api =
                new com.kele.serverlink.telegram.TelegramApi(token, lastTelegramProxy);
        telegramGateway = new com.kele.serverlink.telegram.TelegramGateway(api,
                new com.kele.serverlink.telegram.TelegramGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String chatId, String userId,
                                          String senderName, String text) {
                        onPlatformMessage(com.kele.serverlink.telegram.TelegramGateway.PLATFORM,
                                isGroup, chatId, userId, senderName, text);
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                        onPlatformState(com.kele.serverlink.telegram.TelegramGateway.PLATFORM,
                                connected, reason);
                    }
                }, pollTimeout, recvPrivate);
        gatewayManager.register(telegramGateway);
        telegramGateway.start();
        LOGGER.info("[TG] 已启动（token=***{}）",
                token.length() > 6 ? token.substring(0, 6) : "***");
    }

    /** 启动 Discord 通道。 */
    private void startDiscord() {
        boolean enabled = config.getBoolean("connector.Discord.enable", false);
        String token = config.getString("connector.Discord.token", "").trim();
        if (!enabled) {
            if (discordGateway != null) {
                discordGateway.stop();
                discordGateway = null;
                gatewayManager.unregister(com.kele.serverlink.discord.DiscordGateway.PLATFORM);
                LOGGER.info("[DC] 已关闭（enable=false）");
            }
            return;
        }
        if (token.isEmpty()) {
            LOGGER.error("[DC] connector.Discord.enable=true 但未配置 token，跳过");
            return;
        }
        if (discordGateway != null
                && token.equals(lastDiscordToken)
                && config.getString("connector.Discord.proxy", "").equals(lastDiscordProxy)) {
            return;
        }
        if (discordGateway != null) {
            discordGateway.stop();
        }
        lastDiscordToken = token;
        lastDiscordProxy = config.getString("connector.Discord.proxy", "");
        boolean recvPrivate = config.getBoolean("connector.Discord.receive_private", true);
        java.util.List<String> guilds = config.getIdList("connector.Discord.guild_ids");
        com.kele.serverlink.discord.DiscordApi api =
                new com.kele.serverlink.discord.DiscordApi(token, lastDiscordProxy);
        discordGateway = new com.kele.serverlink.discord.DiscordGateway(api, token,
                new com.kele.serverlink.discord.DiscordGateway.MessageListener() {
                    @Override
                    public void onMessage(boolean isGroup, String channelId, String userId,
                                          String senderName, String text) {
                        onPlatformMessage(com.kele.serverlink.discord.DiscordGateway.PLATFORM,
                                isGroup, channelId, userId, senderName, text);
                    }

                    @Override
                    public void onState(boolean connected, String reason) {
                        onPlatformState(com.kele.serverlink.discord.DiscordGateway.PLATFORM,
                                connected, reason);
                    }
                }, guilds, recvPrivate);
        gatewayManager.register(discordGateway);
        discordGateway.start();
        LOGGER.info("[DC] 已启动（token=***{}）",
                token.length() > 6 ? token.substring(0, 6) : "***");
    }

    /**
     * 读取各平台的会话列表配置（转发/播报/监听/管理员/群名）。
     *
     * <p>QQ 沿用 {@code connector.QQ.permissions.*}；TG/DC 用同名结构放在
     * 自己的 {@code connector.<平台>.permissions.*} 下。
     */
    private void loadPlatformTargets() {
        for (String platform : new String[]{"QQ", "Telegram", "Discord"}) {
            String base = "connector." + platform + ".permissions.";
            gatewayManager.setForwardTargets(platform,
                    config.getIdList(base + "forward_group_ids"));
            gatewayManager.setNoticeTargets(platform,
                    config.getIdList(base + "notice_forward_groups"));
            gatewayManager.setListenTargets(platform,
                    config.getIdList(base + "group_ids"));
            gatewayManager.setAdminIds(platform,
                    config.getIdList(base + "admin_ids"));
            gatewayManager.setAdminGroups(platform,
                    config.getIdList(base + "admin_group_ids"));
            gatewayManager.setConfigChatIds(platform,
                    config.getIdList(base + "config_chat_ids"));
            gatewayManager.setFriendIsAdmin(platform,
                    config.getBoolean(base + "friend_is_admin", false));
            java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
            for (var e : config.getMap(base + "custom_group_name").entrySet()) {
                names.put(e.getKey(), String.valueOf(e.getValue()));
            }
            gatewayManager.setGroupNames(platform, names);
        }
    }

    /** 收到非 QQ 平台的消息 → 统一路由。 */
    private void onPlatformMessage(String platform, boolean isGroup, String groupId,
                                   String userId, String senderName, String text) {
        try {
            if (isGroup && !gatewayManager.shouldAccept(platform, groupId)) {
                return;
            }
            com.kele.serverlink.util.Lang.setContextLanguage(
                    commandSystem != null
                            ? commandSystem.langOf(platform, groupId) : null);
            try {
                handlePlatformMessageInner(platform, isGroup, groupId, userId,
                        senderName, text);
            } finally {
                com.kele.serverlink.util.Lang.clearContextLanguage();
            }
        } catch (Exception e) {
            LOGGER.warn("[{}] 消息处理异常: {}", platform, e.toString());
        }
    }

    /** 非 QQ 平台消息的业务处理（与 QQ 路径对称）。 */
    private void handlePlatformMessageInner(String platform, boolean isGroup, String groupId,
                                            String userId, String senderName, String plain) {
        String commandPrefix = config.getCommandPrefix();
        String commandProbe = stripLeadingMention(plain);
        boolean isCommand = commandProbe.startsWith(commandPrefix);

        // 违禁词拦截
        if (!isCommand && banWordSystem != null
                && config.getBoolean("system.ban_words.enable", false)) {
            String notice = banWordSystem.handle(plain);
            if (notice != null) {
                asyncReplyTo(platform, isGroup, groupId, userId, notice);
                return;
            }
        }

        // 关键词自动回复
        if (!isCommand && keyWordSystem != null
                && config.getBoolean("system.key_words.enable", true)) {
            String[] hit = keyWordSystem.match(plain);
            if (hit != null && !hit[1].isEmpty()) {
                asyncReplyTo(platform, isGroup, groupId, userId, hit[1]);
            }
        }

        // 绑定关系（按平台分组）
        BoundSystem.Player player = boundSystem.findByAccount(platform, userId);
        String displayName = player != null ? player.displayName() : senderName;
        if (displayName == null || displayName.isEmpty()) {
            displayName = Lang.t("k.5183c0f532");
        }

        if (isCommand) {
            boolean isAdmin = gatewayManager.isAdmin(platform, groupId, userId, isGroup);
            com.kele.serverlink.command.CommandSystem.Context ctx =
                    new com.kele.serverlink.command.CommandSystem.Context(
                            platform, isGroup, groupId, userId, displayName, isAdmin);
            handlePlatformCommand(ctx,
                    commandProbe.substring(commandPrefix.length()).trim());
            return;
        }

        // 记录最近活跃会话
        if (isGroup && groupId != null && !groupId.isEmpty()) {
            lastActiveSessionId =
                    com.kele.serverlink.gateway.ChatGatewayManager.sessionId(platform, groupId);
        }

        // 绑定提醒（未绑定的人发言提示一次）
        if (isGroup && config.getBoolean("system.bound_notice.enable", false)
                && boundSystem.findByAccount(platform, userId) == null) {
            long now = System.currentTimeMillis();
            Long last = boundNoticeAt.get(platform + ":" + userId);
            long cooldownMs = 10 * 60 * 1000L;
            if (last == null || now - last > cooldownMs) {
                if (boundNoticeAt.size() > 2048) {
                    boundNoticeAt.entrySet().removeIf(e -> now - e.getValue() > cooldownMs);
                }
                boundNoticeAt.put(platform + ":" + userId, now);
                asyncReplyTo(platform, true, groupId, userId,
                        Lang.t("k.84ffa6aaa4") + Lang.t("k.0cba83c7c9")
                                + config.getCommandPrefix() + Lang.t("k.4800650619")
                                + Lang.t("k.8d47534b57"));
            }
        }

        // 投票关键词（群内发起 / 表决 / 弃票）
        if (voteSystem != null) {
            boolean adminForVote = gatewayManager.isAdmin(platform, groupId, userId, isGroup);
            String voteReply = voteSystem.handleKeyword(
                    isGroup, groupId, userId, displayName, adminForVote, commandProbe);
            if (voteReply != null) {
                asyncReplyTo(platform, isGroup, groupId, userId, voteReply);
                return;
            }
        }

        // 注入游戏
        injectToGame(platform, isGroup, groupId, displayName, plain);
    }

    /** 非 QQ 平台的命令处理。 */
    private void handlePlatformCommand(com.kele.serverlink.command.CommandSystem.Context ctx,
                                       String command) {
        if (commandSystem == null) {
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean replied =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        try {
            commandSystem.execute(command, ctx, text -> {
                replied.set(true);
                replyToPlatform(ctx, text);
            });
        } catch (Exception e) {
            LOGGER.warn("[{}] 命令执行异常: {}", ctx.platform, e.toString());
        }
        if (!replied.get()) {
            String sub = command == null ? "" : command.trim();
            if (sub.length() > 20) {
                sub = sub.substring(0, 20) + "…";
            }
            asyncReplyTo(ctx.platform, ctx.isGroup, ctx.groupId, ctx.userId,
                    Lang.t("k.d95d2724eb") + config.getCommandPrefix() + sub
                            + Lang.t("k.010020ab57") + config.getCommandPrefix()
                            + Lang.t("k.b24db2bedf"));
        }
    }

    /** 回复到命令来源（非 QQ 平台）。 */
    private void replyToPlatform(com.kele.serverlink.command.CommandSystem.Context ctx,
                                 String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        asyncReplyTo(ctx.platform, ctx.isGroup, ctx.groupId, ctx.userId, text);
    }

    /** 异步回复到某平台（群回群、私聊回私聊）。 */
    private void asyncReplyTo(String platform, boolean isGroup, String groupId,
                              String userId, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String key = isGroup ? groupId : userId;
        ioFor(platform + ":" + key).execute(() -> {
            try {
                boolean ok = isGroup
                        ? gatewayManager.sendGroup(
                                com.kele.serverlink.gateway.ChatGatewayManager
                                        .sessionId(platform, groupId), text)
                        : gatewayManager.sendPrivate(platform, userId, text);
                if (ok) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            } catch (Exception e) {
                sentFail.incrementAndGet();
                LOGGER.warn("[Kele] 回复发送失败: {}", e.toString());
            }
        });
    }

    /** 非 QQ 平台的连接状态变化。 */
    private void onPlatformState(String platform, boolean connected, String reason) {
        if (connected) {
            LOGGER.info("[{}] 已连接", platform);
        } else if (reason != null && !reason.isEmpty()) {
            LOGGER.warn("[{}] 连接断开: {}", platform, reason);
        }
    }

    /** 把非 QQ 平台的消息注入游戏。 */
    private void injectToGame(String platform, boolean isGroup, String groupId,
                              String displayName, String plain) {
        if (config.getBoolean("connector.minecraft.enable_receive", true)) {
            String sourceName = config.getString("connector." + platform + ".source_name",
                    platform);
            boolean showPrefix = isGroup
                    && config.getBoolean("connector.minecraft.native_chat.show_group_prefix", true);
            String gname = showPrefix
                    ? gatewayManager.groupNameFor(platform, groupId, sourceName) : "";
            String prefixColor = config.getString(
                    "connector.minecraft.native_chat.prefix_color", "");
            try {
                com.kele.serverlink.mc.ChatInjector.inject(
                        com.kele.serverlink.mc.ChatInjector.buildComponent(
                                gname, showPrefix, displayName, plain, prefixColor));
            } catch (Exception e) {
                LOGGER.warn("[{}] 注入游戏失败: {}", platform, e.toString());
            }
        }
    }
""", 'startExtraPlatforms block')

# ---- 3) QQ 网关注册到 manager ----
rep("""        gateway = new OneBotGateway(oneBotClient);
        oneBotClient.start();""",
    """        gateway = new OneBotGateway(oneBotClient);
        // 注册到多通道管理器（v1.0.4）
        gatewayManager.register(gateway);
        oneBotClient.start();""", 'register onebot')

rep("""            embeddedGensokyo = new EmbeddedGensokyo(wsApi, idMapper, config, appid);
            gateway = new OneBotGateway(embeddedGensokyo);""",
    """            embeddedGensokyo = new EmbeddedGensokyo(wsApi, idMapper, config, appid);
            gateway = new OneBotGateway(embeddedGensokyo);
            gatewayManager.register(gateway);""", 'register embedded')

rep("""        gateway = wsGateway;
        wsClient.connect();""",
    """        gateway = wsGateway;
        gatewayManager.register(gateway);
        wsClient.connect();""", 'register ws')

# ---- 4) stopConnector 注销 ----
rep("""        if (wsClient != null) {
            wsClient.disconnect();
            wsClient = null;
        }
    }""",
    """        if (wsClient != null) {
            wsClient.disconnect();
            wsClient = null;
        }
        // 从多通道管理器注销（v1.0.4）
        gatewayManager.unregister("QQ");
    }""", 'unregister QQ')

# ---- 5) CommandSystem 构造传 manager ----
rep("commandSystem = new CommandSystem(config, boundSystem, gateway);",
    "commandSystem = new CommandSystem(config, boundSystem, gateway, gatewayManager);",
    'CommandSystem ctor')

# ---- 6) ConfigEditor 注入 ----
rep("commandSystem.setConfigChecker(new ConfigChecker(config));",
    """commandSystem.setConfigChecker(new ConfigChecker(config));
        // 配置编辑（v1.0.4）：#改配置 直接改 config.yml 并热重载
        commandSystem.setConfigEditor(new com.kele.serverlink.system.ConfigEditor(
                config, this::reloadAll));""", 'ConfigEditor inject')

# ---- 7) 生命周期：启动时启动额外平台 ----
rep("""            initConfig(server);
            initBound(server);
            startConnector();""",
    """            initConfig(server);
            initBound(server);
            startConnector();
            // 多通道：Telegram / Discord（与 QQ 互不影响）
            startExtraPlatforms();""", 'lifecycle start')

# ---- 8) 热重载时刷新 ----
rep("""        startConnector(previousMode);
        // 投票：重读关键词与类型""",
    """        startConnector(previousMode);
        // 多通道：TG / DC 独立刷新
        startExtraPlatforms();
        // 投票：重读关键词与类型""", 'reload')

# ---- 9) 播报：多平台 ----
rep("""        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                try {
                    if (sendToGroup(groupId, message)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 播报发送到群 {} 失败: {}", groupId, e.toString());
                }
            });
        }
    }""",
    """        for (String sessionId : noticeSessions()) {
            ioFor(sessionId).execute(() -> {
                try {
                    if (sendToSession(sessionId, message)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 播报发送到 {} 失败: {}", sessionId, e.toString());
                }
            });
        }
    }

    /** 播报目标会话列表（所有平台）。 */
    private List<String> noticeSessions() {
        List<String> out = new ArrayList<>();
        for (String gid : noticeGroupIds()) {
            out.add(com.kele.serverlink.gateway.ChatGatewayManager.sessionId("QQ", gid));
        }
        for (String sid : gatewayManager.allNoticeSessions()) {
            if (!sid.startsWith("QQ:")) {
                out.add(sid);
            }
        }
        return out;
    }

    /** 发送到组合会话标识（平台:id）。 */
    private boolean sendToSession(String sessionId, String message) {
        String platform = com.kele.serverlink.gateway.ChatGatewayManager.platformOf(sessionId);
        if ("QQ".equals(platform)) {
            return sendToGroup(com.kele.serverlink.gateway.ChatGatewayManager.rawIdOf(sessionId),
                    message);
        }
        com.kele.serverlink.gateway.ChatGateway gw = gatewayManager.get(platform);
        if (gw == null || !gw.isConnected()) {
            LOGGER.warn("[Kele] {} 未连接，消息未送达 {}", platform, sessionId);
            return false;
        }
        try {
            List<Segment> segs = new ArrayList<>();
            segs.add(Segment.text(message));
            gw.sendGroupMessage(com.kele.serverlink.gateway.ChatGatewayManager.rawIdOf(sessionId),
                    segs);
            return true;
        } catch (Exception e) {
            LOGGER.warn("[Kele] 发送到 {} 失败: {}", sessionId, e.toString());
            return false;
        }
    }""", 'broadcast multi')

# ---- 10) 转发：多平台 ----
rep("""        for (String groupId : forwardGroupIds()) {
            ioFor(groupId).execute(() -> {
                try {
                    if (sendToGroup(groupId, finalMessage)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }
            });
        }
    }""",
    """        for (String sessionId : forwardSessions()) {
            ioFor(sessionId).execute(() -> {
                try {
                    if (sendToSession(sessionId, finalMessage)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 转发到 {} 失败: {}", sessionId, e.toString());
                }
            });
        }
    }

    /** 转发目标会话列表（所有平台）。 */
    private List<String> forwardSessions() {
        List<String> out = new ArrayList<>();
        for (String gid : forwardGroupIds()) {
            out.add(com.kele.serverlink.gateway.ChatGatewayManager.sessionId("QQ", gid));
        }
        for (String sid : gatewayManager.allForwardSessions()) {
            if (!sid.startsWith("QQ:")) {
                out.add(sid);
            }
        }
        return out;
    }""", 'forward multi')

# ---- 11) QQ 路径语言键统一 ----
rep("""        com.kele.serverlink.util.Lang.setContextLanguage(
                isGroup && commandSystem != null ? commandSystem.langOf(groupId) : null);""",
    """        com.kele.serverlink.util.Lang.setContextLanguage(
                isGroup && commandSystem != null
                        ? commandSystem.langOf("QQ", groupId) : null);""", 'QQ lang ctx')

rep("final String hintText = Lang.tl(commandSystem.langOf(groupId),",
    'final String hintText = Lang.tl(commandSystem.langOf("QQ", groupId),', 'QQ hint lang')

# ---- 12) 游戏内 /kele status 加平台 ----
rep("""                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }));""",
    """                    // v1.0.4：其它平台（Telegram / Discord）的连接状态
                    for (var e : gatewayManager.snapshot().entrySet()) {
                        if ("QQ".equals(e.getKey())) {
                            continue;
                        }
                        msg += "\\n" + e.getKey() + ": "
                                + (e.getValue().isConnected()
                                        ? Lang.t("k.e648f8657a") : Lang.t("k.2a86085587"));
                    }
                    final String out = msg;
                    ctx.getSource().sendSuccess(() -> Component.literal(out), false);
                    return 1;
                }));""", 'kele status platforms')

# ---- 13) 投票按平台 ----
rep("""            for (String account : p.accounts.getOrDefault(PLATFORM_QQ, List.of())) {""",
    """            for (String account : p.accounts.getOrDefault(PLATFORM_QQ, List.of())) {""",
    'noop')  # VoteSystem 在别的文件，这里跳过

with open(CORE, 'w', encoding='utf-8', newline='\n') as f:
    f.write(src)

print('patched sections:', len(changes))
for c in changes:
    print('  -', c)
