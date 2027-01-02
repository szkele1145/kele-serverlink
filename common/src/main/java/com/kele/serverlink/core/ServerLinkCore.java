package com.kele.serverlink.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.command.CommandSystem;
import com.kele.serverlink.mc.ChatInjector;
import com.kele.serverlink.mc.CommandExecutor;
import com.kele.serverlink.mc.GameEventBroadcaster;
import com.kele.serverlink.onebot.OneBotClient;
import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.qq.EmbeddedGensokyo;
import com.kele.serverlink.qq.OneBotGateway;
import com.kele.serverlink.qq.QQGateway;
import com.kele.serverlink.qq.WsGateway;
import com.kele.serverlink.system.BanWordSystem;
import com.kele.serverlink.system.BoundSystem;
import com.kele.serverlink.system.KeyWordSystem;
import com.kele.serverlink.system.TodoSystem;
import com.kele.serverlink.util.ColorCodes;
import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.vote.VoteSystem;
import com.kele.serverlink.system.ActiveWhiteList;
import com.kele.serverlink.system.Announcer;
import com.kele.serverlink.system.ConfigChecker;
import com.kele.serverlink.system.StartupCommands;
import com.kele.serverlink.system.PlayerStats;
import com.kele.serverlink.whitelist.WhitelistManager;
import com.kele.serverlink.ws.QQOfficialAPIError;
import com.kele.serverlink.ws.IdMapper;
import com.kele.serverlink.ws.QQOfficialClient;
import com.kele.serverlink.ws.QQOfficialWSClient;
import com.kele.serverlink.ws.QQReplyPool;
import com.kele.serverlink.ws.QQTokenManager;
import com.kele.serverlink.ws.protocol.QQProtocol;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import com.kele.serverlink.util.Lang;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * kele's ServerLink —— QQ ↔ Minecraft 双向互通。
 *
 * <p>单 mod 架构（不再依赖 MCDReforged 插件），跨平台（Windows / Linux），
 * 两种 QQ 接入方式：
 * <ul>
 *   <li><b>onebot</b>：连任意 OneBot v11 实现（NapCat / Lagrange / 各类 OneBot 服务端）。
 *       mod 只连出去、<b>不监听端口</b>；OneBot 侧用真实 QQ 号，
 *       绑定 / 加白可直接使用。</li>
 *   <li><b>ws</b>：直连 QQ 官方开放平台 WS。官方只给 openid，
 *       绑定走虚拟号映射。</li>
 * </ul>
 */
/**
 * 平台无关的业务核心。三个平台入口（NeoForge/Forge/Fabric）各自订阅事件，
 * 把事件数据抽成普通参数调用这里的方法 —— 保证三平台功能完全一致。
 */
public class ServerLinkCore {

    public static final String MODID = "keleserverlink";
    public static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink");

    /** 配置。 */
    private volatile YamlConfig config;
    /** 绑定系统。 */
    private volatile BoundSystem boundSystem;
    /** 命令系统。 */
    private volatile CommandSystem commandSystem;
    /** 白名单管理。 */
    private volatile WhitelistManager whitelistManager;
    /** 游戏内服务端管理菜单。 */
    private volatile com.kele.serverlink.system.MenuSystem menuSystem;
    /** 违禁词系统。 */
    private volatile BanWordSystem banWordSystem;
    /** 关键词系统。 */
    private volatile KeyWordSystem keyWordSystem;
    /** 待办系统。 */
    private volatile TodoSystem todoSystem;
    /** MC 命令执行器（不需要 RCON）。 */
    private volatile CommandExecutor commandExecutor;
    /** MC 游戏事件播报（成就/死亡 → QQ）。 */
    private volatile GameEventBroadcaster gameEventBroadcaster;
    /** 服务器实例（ServerStarted 后有效）。 */
    private volatile MinecraftServer serverInstance;

    /** onebot 模式客户端。 */
    private volatile OneBotClient oneBotClient;
    /** ws 模式客户端。 */
    private volatile QQOfficialWSClient wsClient;
    private volatile QQOfficialClient wsApi;
    private volatile QQReplyPool wsReplyPool;
    private volatile QQTokenManager wsTokenManager;
    /** ws 模式虚拟号映射（openid ↔ 虚拟号/配置槽位）。 */
    private volatile IdMapper idMapper;

    /**
     * QQ 网关门面 —— <b>上层逻辑只依赖它，不依赖具体实现</b>。
     *
     * <p>这是「两种模式效果完全一致」的结构保证：onebot 与 ws 的底层协议
     * 完全不同，但上层（消息路由、命令、绑定、白名单）看到的接口一模一样。
     * 如果上层直接依赖具体实现，就会出现「onebot 能绑、ws 不能绑」这类
     * 模式间的不一致 —— 历史上就因为「修了一边没修对称的另一边」反复出问题。
     */
    private volatile QQGateway gateway;

    /**
     * 多通道网关管理器（v1.0.4）。
     *
     * <p>QQ / Telegram / Discord 可同时开启；上层逻辑只认 manager，
     * 保证平台间行为一致（与「QQ 两模式共用一个门面」同一设计思路）。
     */
    private final com.kele.serverlink.gateway.ChatGatewayManager gatewayManager =
            new com.kele.serverlink.gateway.ChatGatewayManager();

    /** 热重载/停服互斥：并发 reload 或 reload 与停服交错会双建连接器、丢状态。 */
    private final Object reloadLock = new Object();

    /** 入站消息去重（QQ onebot/ws 带消息 id；重放/重投不重复执行命令）。 */
    private final java.util.Map<String, Long> seenMessages =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 消息 id 是否已处理过（10 分钟窗口；无 id 不去重）。 */
    private boolean isDuplicateMessage(String key) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (seenMessages.size() > 4096) {
            seenMessages.entrySet().removeIf(e -> now - e.getValue() > 600_000L);
            if (seenMessages.size() > 8192) {
                seenMessages.clear();
            }
        }
        return seenMessages.putIfAbsent(key, now) != null;
    }

    /** 注入游戏前剥 § 颜色码/换行/控制字符，防伪造管理员消息。 */
    private static String sanitizeForGame(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("§.", "").replace("§", "")
                .replaceAll("[\\r\\n]+", " ")
                .replaceAll("[\\x00-\\x1F\\x7F]", "");
    }

    /** Telegram 网关实例（启用时非空）。 */
    private volatile com.kele.serverlink.telegram.TelegramGateway telegramGateway;
    /** Discord 网关实例（启用时非空）。 */
    private volatile com.kele.serverlink.discord.DiscordGateway discordGateway;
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

    /** 当前模式（onebot / ws）。 */
    private volatile String mode = "onebot";
    /**
     * 是否使用**内置官方转接器**（type=onebot + onebot.mode=embedded）。
     *
     * <p>它复用 ws 的官方协议栈，但把官方事件**转成 OneBot v11 格式**再交给
     * {@link #onOneBotEvent} —— 这样绑定/投票/关键词/命令等 onebot 逻辑
     * 零改动复用，与「连外部 OneBot 服务端」的行为天然一致。
     */
    private volatile boolean embeddedOneBot;
    /** 内置官方转接器实例（embeddedOneBot 时非空）。 */
    private volatile EmbeddedGensokyo embeddedGensokyo;
    /** 上次实际生效的官方凭证（热重载时判断是否要重建连接器）。 */
    private String lastOfficialAppid = "";
    private String lastOfficialSecret = "";
    private boolean lastOfficialSandbox;

    /**
     * 出站 IO 线程池（MC→QQ 的 HTTP 发送）。
     *
     * <p><b>为什么必须异步</b>：{@code ServerChatEvent} 在**主线程**触发，而
     * 往 QQ 发消息是 HTTP 请求（几百毫秒到几秒）。同步发会把主线程卡在网络
     * IO 上 —— 表现为 TPS 下跌、注入到游戏的 QQ 消息积压（用户感知为「双向
     * 都丢消息」），严重时触发服务端看门狗重启。
     */
    /**
     * 出站分区执行器：**同一个群的消息串行，不同群并行**。
     *
     * <p>为什么不能简单开多线程：官方要求同一 {@code msg_id} 的
     * {@code msg_seq} 递增不重复，并发发同一个群会撞 seq、也会让消息乱序。
     * 所以按 {@code groupId} 哈希固定分区到 N 个**单线程**执行器：
     * <ul>
     *   <li>同群 → 落到同一个执行器 → 天然串行，seq 与顺序都安全；</li>
     *   <li>跨群 → 分布在不同执行器 → 并行提升吞吐；</li>
     *   <li>每个执行器内部串行，也顺带避免了打爆官方频率限制。</li>
     * </ul>
     */
    private volatile java.util.concurrent.ExecutorService[] ioExecutors =
            createIoExecutors(4);

    /** 有界单线程执行器：洪泛时丢弃新任务而非无界排队 OOM。 */
    private static java.util.concurrent.ExecutorService boundedSingle(String name, int capacity) {
        return new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L,
                java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(capacity),
                r -> {
                    Thread t = new Thread(r, name);
                    t.setDaemon(true);
                    return t;
                },
                new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    }

    private static java.util.concurrent.ExecutorService[] createIoExecutors(int n) {
        java.util.concurrent.ExecutorService[] arr =
                new java.util.concurrent.ExecutorService[n];
        for (int i = 0; i < n; i++) {
            arr[i] = boundedSingle("KeleServerLink-IO-" + i, 512);
        }
        return arr;
    }

    /** 停服后重启（单人世界重开等）时重建已关闭的 IO 执行器。 */
    private void ensureIoExecutors() {
        java.util.concurrent.ExecutorService[] arr = ioExecutors;
        for (java.util.concurrent.ExecutorService e : arr) {
            if (e.isShutdown()) {
                ioExecutors = createIoExecutors(arr.length);
                return;
            }
        }
    }

    /** 按群号选择执行器（同群必然同区）。 */
    private java.util.concurrent.ExecutorService ioFor(String groupId) {
        int idx = Math.floorMod(groupId == null ? 0 : groupId.hashCode(),
                ioExecutors.length);
        return ioExecutors[idx];
    }

    /** 出站发送计数（排查丢消息用）。 */
    private final java.util.concurrent.atomic.AtomicLong sentOk =
            new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong sentFail =
            new java.util.concurrent.atomic.AtomicLong();

    /** 添加定时广播的交互向导（群内多步问答，会话期间输入不转发游戏）。 */
    private volatile com.kele.serverlink.system.AnnounceWizard announceWizard;

    /**
     * 群显示名（{@code group_names.json}，由 {@code #设置群名} 维护）。
     *
     * <p>独立文件而非写进 config.yml：写 config.yml 会抹掉用户手写的注释。
     */
    private volatile com.kele.serverlink.system.GroupNames groupNames;

    /**
     * 最近一次收到群消息的群号（配置形态）。
     *
     * <p>用途：{@code forward_group_ids} 与 {@code group_ids} 都空时，
     * 游戏内聊天默认发到「最近有消息的群」—— 否则用户不填群号就完全
     * 发不出去，而且日志里连一次发送尝试都没有（真机反馈）。
     */
    private volatile String lastActiveGroupId = "";

    /** 投票系统（关键词驱动 + 命令查看；结算由调度任务每秒推进）。 */
    private volatile VoteSystem voteSystem;
    /** 定时广播 + 卡顿告警（共用同一秒级调度）。 */
    private volatile Announcer announcer;
    /** 启动指令（开服执行 / 手动执行）。 */
    private volatile StartupCommands startupCommands;
    /**
     * 绑定提醒的限频记录（userId → 上次提示时间）。
     *
     * <p>只在冷却期内有意义（10 分钟）。旧实现只写不删 —— 活跃群里每个人
     * 都留一条，长期运行会缓慢增长。超过阈值时清理过期项。
     */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 活跃白名单。 */
    private volatile ActiveWhiteList activeWhiteList;
    /** 离开时间记录（用于延迟离开播报与防重连刷屏）。 */
    private final java.util.Map<String, Long> leaveAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 玩家统计（在线时长 / 发言 / 死亡）。 */
    private volatile PlayerStats playerStats;
    /** 在线开始时间（登出时结算时长）。 */
    /** 上次结算在线时长的时间（毫秒），用于定期落盘。 */
    private long lastOnlineFlushAt;

    private final java.util.Map<String, Long> loginTimes = new java.util.concurrent.ConcurrentHashMap<>();
    /** 投票结算调度（1 秒一次）。 */
    private volatile java.util.concurrent.ScheduledExecutorService voteScheduler;

    public ServerLinkCore() {
    }

    /** 平台入口在订阅完事件后调用（日志 + 确保 McBridge 已注入）。 */
    public void init() {
        McBridge.get();  // 缺注入立即失败，便于定位
        LOGGER.info(Lang.t("k.589d8ac269"));
    }

    // ------------------------------------------------------------------ //
    // 生命周期
    // ------------------------------------------------------------------ //

    private void initCommands() {
        // 热重载复用同一 CommandSystem：群语言、MCDR 桥接文件、控制台
        // 捕获窗、待确认安装等状态不丢；只更新网关与各子系统引用。
        if (commandSystem == null || !commandSystem.uses(config, boundSystem)) {
            commandSystem = new CommandSystem(config, boundSystem, gateway, gatewayManager);
        } else {
            commandSystem.setGateway(gateway);
            commandSystem.loadLanguagesFromConfig();
        }
        commandSystem.setGroupNames(groupNames);
        commandSystem.setCommunity(community,this::syncMemberRole);
        commandSystem.setChart((ctx,range) -> {
            String sid = com.kele.serverlink.gateway.ChatGatewayManager.sessionId(ctx.platform,ctx.groupId);
            var pool = reportIO;
            if (pool == null) return;
            if (!chartBusy.compareAndSet(false,true)) {
                boolean en = "en_us".equals(commandSystem.langOf(ctx.platform,ctx.groupId));
                ioFor(sid).execute(() -> sendToSession(sid,en?"Chart in progress. Try again shortly.":"正在生成统计图，请稍后再试。"));
                return;
            }
            pool.execute(() -> { try { sendChart(sid,range); } finally { chartBusy.set(false); } });
        });
        commandSystem.setSendStats(sentOk::get, sentFail::get);
        commandSystem.setAnnouncer(announcer);
        commandSystem.setAnnounceWizard(announceWizard);
        if (whitelistManager != null) {
            commandSystem.setWhitelistManager(whitelistManager);
        }
        if (banWordSystem != null) {
            commandSystem.setBanWordSystem(banWordSystem);
        }
        if (keyWordSystem != null) {
            commandSystem.setKeyWordSystem(keyWordSystem);
        }
        if (todoSystem != null) {
            commandSystem.setTodoSystem(todoSystem);
        }
        commandSystem.setServer(serverInstance);
        if (commandExecutor != null) {
            commandSystem.setCommandExecutor(commandExecutor);
        }
        if (idMapper != null) {
            commandSystem.setIdMapper(idMapper);
        }
        if (voteSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }
        commandSystem.setConfigChecker(new ConfigChecker(config));
        // 配置编辑（v1.0.4）：#改配置 直接改 config.yml 并热重载
        commandSystem.setConfigEditor(new com.kele.serverlink.system.ConfigEditor(
                config, this::reloadAll));
        if (playerStats != null) {
            commandSystem.setPlayerStats(playerStats);
        }
        if (startupCommands != null) {
            commandSystem.setStartupCommands(startupCommands);
        }
        if (activeWhiteList != null) {
            commandSystem.setActiveWhiteList(activeWhiteList);
        }
        // 热重载：重新读盘 + 按新模式重启连接器（连接器换网关，命令/绑定
        // 等系统对象保持 —— 数据都在同一个实例里）
        commandSystem.setReloadRunnable(this::reloadAll);
        runStartupSelfTest();
    }

    public void onServerStarted(MinecraftServer server) {
        ensureIoExecutors();
        serverInstance = server;
        ChatInjector.setServer(server);
        try {
            initConfig(server);
            initBound(server);
            menuSystem = new com.kele.serverlink.system.MenuSystem(
                    config, this::reloadAll, community, whitelistManager, server, reportIO);
            startConnector();
            if (commandSystem == null) initCommands();
            // 多通道：Telegram / Discord（与 QQ 互不影响）
            startExtraPlatforms();
            initVote();
        } catch (Exception e) {
            LOGGER.error("[Kele] 初始化失败: {}", e.toString(), e);
        }
        // 开机通知（在初始化完成后发 —— 网关已就绪才发得出去）
        if (config != null
                && config.getBoolean("connector.minecraft.server_start_notice", true)) {
            broadcastNotice(Lang.t("k.77e1d0c166"));
        }
    }

    /**
     * 把「当前在线玩家」的时长结算到 stats，并把起点重置为现在。
     *
     * <p><b>为什么需要</b>：在线时长原来只在 {@code PlayerLoggedOutEvent}
     * 里结算。服务器**崩溃 / 被强杀**时玩家不会触发 logout，`loginTimes`
     * 里的整段时长就随进程消失（用户反馈「重启时还有玩家在线，这次时长
     * 不计入」）。
     *
     * <p>定期结算把损失限制在结算间隔内（当前 1 分钟），而不是整段会话。
     */
    private void flushOnlineTime() {
        long now = System.currentTimeMillis();
        lastOnlineFlushAt = now;
        if (playerStats == null || loginTimes.isEmpty()) {
            return;
        }
        for (java.util.Map.Entry<String, Long> e : loginTimes.entrySet()) {
            Long start = e.getValue();
            if (start == null) {
                continue;
            }
            long elapsedMs = now - start;
            if (elapsedMs < 1000L) {
                continue;
            }
            try {
                playerStats.addOnlineSeconds(e.getKey(), elapsedMs / 1000L);
                // 重置起点：下次只结算增量，不会重复累加
                e.setValue(now);
            } catch (Exception ex) {
                LOGGER.debug("[统计] 结算 {} 在线时长失败: {}", e.getKey(), ex.toString());
            }
        }
    }

    private volatile java.util.concurrent.ExecutorService reportIO;
    private volatile com.kele.serverlink.system.OnlineReport report;
    private final java.util.concurrent.atomic.AtomicBoolean chartBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile com.kele.serverlink.system.ServerCards cards;
    private volatile java.util.List<String> latestNames=java.util.List.of();
    private volatile int latestLimit;
    private volatile String latestTicks="—";
    private static long heapMiB() {
        Runtime r=Runtime.getRuntime();return (r.totalMemory()-r.freeMemory())/1048576;
    }
    private void recordVisit(String name) {
        var pool=reportIO;
        if(pool==null || !config.getBoolean(REPORT+"enable",true)) return;
        long at=System.currentTimeMillis();
        pool.execute(() -> {try { cards.visit(name,at); } catch(java.io.IOException e){LOGGER.warn("[档案] 记录失败：{}",e.toString());}});
    }
    private volatile com.kele.serverlink.system.Community community;
    private String weeklySent="";
    private void syncMemberRole(String user) {
        String guild=config.getString("system.community.discord_guild","");
        String role=config.getString("system.community.discord_role","");
        if(guild.isBlank() || role.isBlank()) return;
        ioFor("Discord:roles").execute(() -> {
            var gw=gatewayManager.get("Discord");
            boolean linked=boundSystem.findByAccount("Discord",user)!=null;
            if(!(gw instanceof com.kele.serverlink.discord.DiscordGateway dc) || !dc.memberRole(guild,user,role,linked))
                LOGGER.warn("[Discord] 身份组同步失败，请检查服务器 ID、权限和角色层级");
        });
    }
    private long nextSample;
    private String dailySent = "";
    private static final String REPORT = "system.online_report.";

    private void sampleOnline() {
        long now = System.currentTimeMillis();
        var pool = reportIO;
        if (pool == null || now < nextSample || !config.getBoolean(REPORT+"enable",true)) return;
        nextSample = now + 60000;
        var server = serverInstance;
        server.execute(() -> {
            if (pool != reportIO) return;
            var players = new ArrayList<String>();
            boolean filter = config.getBoolean(REPORT+"filter_bots",true);
            for (var player : server.getPlayerList().getPlayers()) {
                if (!filter || !isBotPlayer(player.getName().getString())) players.add(player.getUUID().toString());
            }
            latestNames=java.util.List.copyOf(com.kele.serverlink.mc.ServerQuery.onlinePlayers(server));
            latestLimit=com.kele.serverlink.mc.ServerQuery.maxPlayers(server);
            var ticks=com.kele.serverlink.mc.ServerQuery.tickStats(server);
            latestTicks=String.format(java.util.Locale.ROOT,"%.2f TPS    /    %.2f MSPT",ticks.tps,ticks.averageMs);
            long at = System.currentTimeMillis();
            pool.execute(() -> {
                try {
                    report.sample(at,players);
                    cards.sample(at,ticks.tps,ticks.averageMs,heapMiB());
                    var date = java.time.LocalDateTime.now();
                    String today = date.toLocalDate().toString();
                    if(date.getDayOfWeek()==java.time.DayOfWeek.MONDAY && !today.equals(weeklySent)
                            && date.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")).equals(config.getString("system.community.weekly_time",""))) {
                        weeklySent=today;
                        var targets=noticeSessions();
                        for(String sid:new java.util.LinkedHashSet<>(config.getStringList(REPORT+"daily_groups"))) if(targets.contains(sid)) sendChart(sid,"@week");
                    }
                    if (!today.equals(dailySent) && date.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                            .equals(config.getString(REPORT+"daily_time",""))) {
                        dailySent = today;
                        var allowed = noticeSessions();
                        for (String sid : new java.util.LinkedHashSet<>(config.getStringList(REPORT+"daily_groups"))) {
                            if (allowed.contains(sid)) sendChart(sid,"24h");
                        }
                    }
                } catch (Exception e) { LOGGER.warn("[在线统计] 采样或日报异常：{}",e.toString()); }
            });
        });
    }

    private void sendChart(String sid, String range) {
        String platform = com.kele.serverlink.gateway.ChatGatewayManager.platformOf(sid);
        String id = com.kele.serverlink.gateway.ChatGatewayManager.rawIdOf(sid);
        boolean en = commandSystem != null && "en_us".equals(commandSystem.langOf(platform,id));
        try {
            String name=config.getString(REPORT+"name","Minecraft");
            boolean dark="dark".equals(config.getString(REPORT+"theme","light"));
            com.kele.serverlink.system.OnlineReport.Result result;
            if(range.equals("@week")) {
                var monday=java.time.LocalDate.now().with(java.time.DayOfWeek.MONDAY);
                result=cards.week(monday,name,dark,en);
            } else if(range.equals("@status")) {
                var names=latestNames;
                result=com.kele.serverlink.system.ServerCards.card(name+(en?" / Server status":" / 服务器状态"),List.of(
                    (en?"Online  ":"在线人数  ")+names.size()+" / "+latestLimit,latestTicks,
                    (en?"Heap  ":"堆内存  ")+heapMiB()+" MiB / "+Runtime.getRuntime().maxMemory()/1048576+" MiB",
                    names.isEmpty()?(en?"No players":"暂无在线玩家"):String.join("   ",names)),dark,McBridge.get().dataDir(serverInstance).resolve("server-icon.png"),names.stream().map(cards::skin).filter(java.util.Objects::nonNull).filter(java.nio.file.Files::isRegularFile).limit(16).toList());
            } else if(range.startsWith("@perf ")) result=cards.performance(range.substring(6),name,dark,en);
            else if(range.startsWith("@player ")) {
                String who=range.substring(8);
                var entry=playerStats.get(who);
                if(entry==null && !latestNames.contains(who)) result=new com.kele.serverlink.system.OnlineReport.Result(null,en?"No record for this player.":"找不到该玩家，请检查游戏名和大小写。");
                else result=cards.profile(who,entry==null?0:entry.onlineSeconds,entry==null?0:entry.deaths,entry==null?0:entry.messages,latestNames.contains(who),dark,en);
            } else result=report.render(range,name,dark,en,config.getCommandPrefix());
            ioFor("QQ".equals(platform)?id:sid).execute(() -> {
                byte[] image = result.png();
                try {
                    if (image != null) {
                        if ("QQ".equals(platform) && "onebot".equals(mode) && !embeddedOneBot) {
                            gateway.sendGroupMessage(id,List.of(Segment.image("base64://"+java.util.Base64.getEncoder().encodeToString(image))));
                            return;
                        }
                        if ("QQ".equals(platform) && wsApi != null && idMapper != null) {
                            // 官方 WS 和内置 OneBot 共用官方 API，槽位号优先于虚拟群号。
                            String openid = idMapper.openidOfSlot(id);
                            if (openid == null || openid.isBlank()) openid = idMapper.toOpenid(id);
                            if (openid == null || openid.isBlank()) throw new IllegalStateException("缺少群 OpenID");
                            wsApi.sendGroupPng(openid, image);
                            return;
                        }
                        var gw = gatewayManager.get(platform);
                        if (gw instanceof com.kele.serverlink.telegram.TelegramGateway tg && tg.sendChart(id,image)) return;
                        if (gw instanceof com.kele.serverlink.discord.DiscordGateway dc && dc.sendChart(id,image)) return;
                    }
                } catch (Exception e) { LOGGER.warn("[在线统计] 发图失败，改发文字"); }
                sendToSession(sid,result.caption());
            });
        } catch (Exception e) {
            LOGGER.warn("[在线统计] 生成失败：{}",e.toString());
            ioFor(sid).execute(() -> sendToSession(sid,en?"Check report storage permissions.":"统计读取失败，请检查 online 目录权限。"));
        }
    }

    public void onServerStopping() {
        synchronized (reloadLock) {
            onServerStoppingLocked();
        }
    }

    private void onServerStoppingLocked() {
        menuSystem = null;
        var pool = reportIO;
        reportIO = null;
        if (pool != null) {
            pool.shutdown();
            if (config != null && config.getBoolean(REPORT + "enable", true)) {
                try { report.lifecycle(false, System.currentTimeMillis()); }
                catch (java.io.IOException e) { LOGGER.warn("[在线统计] 无法保存停服标记：{}", e.toString()); }
            }
        }
        // 关机通知（先发再停连接器 —— 停了就发不出去了）
        if (config != null
                && config.getBoolean("connector.minecraft.server_stop_notice", true)) {
            try {
                broadcastNotice(Lang.t("k.da673c376d"));
            } catch (Exception e) {
                LOGGER.warn("[Kele] 关机通知发送失败: {}", e.toString());
            }
        }
        try {
            flushOnlineTime();
        } catch (Exception e) {
            LOGGER.warn("[统计] 关服结算在线时长失败: {}", e.toString());
        }
        stopVoteScheduler();
        stopConnector();
        // 停 TG/DC（旧实现停服不停，轮询/WS 线程残留且重启双连接）
        if (telegramGateway != null) {
            try { telegramGateway.stop(); } catch (Exception ignored) { }
            telegramGateway = null;
            gatewayManager.unregister(com.kele.serverlink.telegram.TelegramGateway.PLATFORM);
        }
        if (discordGateway != null) {
            try { discordGateway.stop(); } catch (Exception ignored) { }
            discordGateway = null;
            gatewayManager.unregister(com.kele.serverlink.discord.DiscordGateway.PLATFORM);
        }
        // 停出站 IO 执行器（重启时 ensureIoExecutors 重建）
        for (java.util.concurrent.ExecutorService e : ioExecutors) {
            e.shutdown();
        }
        ChatInjector.setServer(null);
    }

    /**
     * 初始化投票系统并启动结算调度。
     *
     * <p>结算每秒一次：检查超时 / 提前通过 / 已不可能通过，终结时把结果
     * 播报到转发群。投票状态本身在 {@link com.kele.serverlink.vote.Vote}
     * 内部加锁，调度线程与 QQ 事件线程并发安全。
     */
    private void initVote() {
        voteSystem = new VoteSystem(config, boundSystem, () -> serverInstance);
        // 关服动作：先广播再延迟关服（延迟 5s 让 QQ 消息发出去、玩家看到提示）
        voteSystem.setShutdownAction(() -> {
            broadcastNotice(Lang.t("k.2162468603"));
            try {
                serverInstance.execute(() -> {
                    // 再等 5 秒：QQ 发送是异步的，立即 halt 可能丢消息
                    java.util.concurrent.CompletableFuture.delayedExecutor(5, java.util.concurrent.TimeUnit.SECONDS)
                            .execute(() -> serverInstance.halt(false));
                });
            } catch (Exception e) {
                LOGGER.error("[投票] 关服动作失败: {}", e.toString());
            }
        });
        if (commandSystem != null) {
            commandSystem.setVoteSystem(voteSystem);
        }
        stopVoteScheduler();
        voteScheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "KeleServerLink-Vote");
            t.setDaemon(true);
            return t;
        });
        voteScheduler.scheduleWithFixedDelay(() -> {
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
                // MCDR/#执行 结果回传：轮询回传文件，有就发群
                if (commandSystem != null) {
                    if (config.getBoolean("mcdr.enable",true)) commandSystem.pollMcdrReplies();
                }
                // 每 60 秒把在线玩家的时长落盘（防崩溃丢整段）
                sampleOnline();
                var pool=reportIO;
                if(pool!=null && community!=null && !config.getString("system.community.shared_dir","").isBlank()) {
                    pool.execute(()-> {
                        try {community.tick(latestNames.size(),message->serverInstance.execute(()->ChatInjector.inject(message)));}
                        catch(Exception e){LOGGER.warn("[多服] 请检查共享目录：{}",e.toString());}
                    });
                }
                if (System.currentTimeMillis() - lastOnlineFlushAt >= 60_000L) {
                    flushOnlineTime();
                }
            } catch (Exception e) {
                LOGGER.error(Lang.t("k.b85c4b81e1"), e.toString());
            }
        }, 1, 1, java.util.concurrent.TimeUnit.SECONDS);
        // 定时广播 + 卡顿告警：与投票共用这条秒级调度（少开线程）
        announcer = new Announcer(config, () -> serverInstance, this::sendToGroup);
        // 群内添加的条目存独立 json（写 config.yml 会抹掉用户注释）
        java.nio.file.Path announceDir = McBridge.get().dataDir(serverInstance).resolve("config").resolve("keleserverlink");
        announcer.setItemsFile(announceDir.resolve("announce_items.json"));
        announceWizard = new com.kele.serverlink.system.AnnounceWizard(announcer);
        // **补注入**：startConnector 里那两行执行时 announcer 还没创建
        // （initVote 在 startConnector 之后运行），当时传进去的是 null。
        // 这就是「#广播 报系统未初始化」的根因。
        if (commandSystem != null) {
            commandSystem.setAnnouncer(announcer);
            commandSystem.setAnnounceWizard(announceWizard);
        // #mcdr 走文件桥接（config/keleserverlink/mcdr_bridge.json）——
        // 不占用端口，不依赖控制台输出捕获（面板给 stdout 加前缀会破坏解析）
        commandSystem.setMcdrBridgeFile(McBridge.get().dataDir(serverInstance)
                .resolve("config").resolve("keleserverlink").resolve("mcdr_bridge.json"));
        // ConsoleTee：JVM 内部 hook System.out，捕获 QB 等插件用 say 输出到游戏的
        // 完整内容（面板的 [Server] 前缀是外层加的，不影响内部 hook）——
        // 与文件桥接并存：桥接执行命令，ConsoleTee 抓回显
        com.kele.serverlink.mc.ConsoleTee.install();
        com.kele.serverlink.mc.ConsoleTee.setListener(
                line -> commandSystem.onConsoleLine(line));
        // 语言持久化：各群语言存独立文件（不动 config.yml，避免抹掉用户注释）
        java.nio.file.Path langDir = McBridge.get().dataDir(serverInstance)
                .resolve("config").resolve("keleserverlink");
        // 语言持久化到 config.yml（Kele.language / Kele.group_languages）
        commandSystem.loadLanguagesFromConfig();
        com.kele.serverlink.util.Lang.setPersistGetter(
                () -> commandSystem.configString("Kele.language", ""));
        com.kele.serverlink.util.Lang.setPersistHook(() -> {
            commandSystem.setConfigString("Kele.language",
                    com.kele.serverlink.util.Lang.current());
        });
        }

        // 启动指令：初始化后立即执行一次（原版语义：开服自动跑）
        startupCommands = new StartupCommands(config, () -> serverInstance, () -> commandExecutor);
        // 命令系统在 startConnector 里创建并注入过一轮，但那时 startupCommands
        // 还没建（初始化顺序：startConnector -> initVote）→ 这里必须补注入，
        // 否则 #启动指令 永远报「未初始化」（真机验证抓到）
        if (commandSystem != null) {
            commandSystem.setStartupCommands(startupCommands);
        }
        if (startupCommands.enabled()) {
            try {
                LOGGER.info("[Kele] 执行启动指令：{}", startupCommands.executeAll());
            } catch (Exception e) {
                LOGGER.error("[Kele] 启动指令执行异常: {}", e.toString());
            }
        }
        LOGGER.info("[Kele] 投票系统已初始化");
    }

    /** 停止投票结算调度。 */
    private void stopVoteScheduler() {
        if (voteScheduler != null) {
            voteScheduler.shutdownNow();
            voteScheduler = null;
        }
    }

    /** 初始化配置。 */
    private void initConfig(MinecraftServer server) {
        Path configDir = McBridge.get().dataDir(server).resolve("config").resolve("keleserverlink");
        // 日志文件与配置放同一目录：排障时把整个 config/keleserverlink/ 打包即可
        KeleFileLog.init(configDir);
        Path configFile = configDir.resolve("config.yml");
        if (!java.nio.file.Files.exists(configFile)) LOGGER.info("[Kele] 首次使用：在 {} 配置机器人和群号 → /kele reload → /kele test → 群内发 #帮助",configFile);
        config = new YamlConfig(configFile);
        try {
            config.load();
        } catch (Exception e) {
            LOGGER.error("[Kele] 读取配置失败: {}", e.toString());
        }
        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        embeddedOneBot = false;
        if ("onebot".equals(mode)) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            if (sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in")) {
                // 内置官方转接器：复用 ws 的官方协议栈
                embeddedOneBot = true;
                mode = "ws";
            }
        }
        LOGGER.info("[Kele] 配置已加载：{}（连接方式={}{}）", configFile, mode,
                embeddedOneBot ? Lang.t("k.aff8d420a9") : "");
    }

    /**
     * 归一化连接方式取值。
     *
     * <p>接受 {@code ws} / {@code onebot}，并兼容 {@code official} 别名
     * （早期默认模板写的是 {@code official}，而代码只认 {@code ws} ——
     * 用户照模板什么都不改，会被当成 onebot 去连本地端口，白白连不上）。
     * 其余取值一律按 {@code onebot}（最常用、无凭证门槛）。
     */
    private static String normalizeMode(String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (v.equals("ws") || v.equals("official")) {
            return "ws";
        }
        if (v.equals("onebot") || v.equals("ob11") || v.equals("onebot11")) {
            return "onebot";
        }
        if (!v.isEmpty()) {
            LOGGER.warn("[Kele] 未知连接方式 '{}'，按 onebot 处理", raw);
        }
        return "onebot";
    }

    /** 初始化绑定系统。 */
    private void initBound(MinecraftServer server) {
        Path dataDir = McBridge.get().dataDir(server).resolve("config").resolve("keleserverlink");
        boundSystem = new BoundSystem(dataDir.resolve("players.json"));
        boundSystem.load();
        whitelistManager = new WhitelistManager(server);

        banWordSystem = new BanWordSystem(dataDir.resolve("ban_words.json"));
        banWordSystem.load();

        keyWordSystem = new KeyWordSystem(dataDir.resolve("key_words.json"));
        keyWordSystem.load();

        todoSystem = new TodoSystem(dataDir.resolve("todos.json"));
        todoSystem.load();

        playerStats = new PlayerStats(dataDir.resolve("stats.json"));
        playerStats.load();
        report = new com.kele.serverlink.system.OnlineReport(dataDir.resolve("online"),java.time.Clock.systemDefaultZone());
        cards=new com.kele.serverlink.system.ServerCards(dataDir.resolve("online"),report);
        reportIO = boundedSingle("Kele-Online", 256);
        community=new com.kele.serverlink.system.Community(config,dataDir.resolve("requests"),
                (sid,text)->{
                    if(sid.startsWith("Game:")) serverInstance.execute(()->{
                        var player=serverInstance.getPlayerList().getPlayer(java.util.UUID.fromString(sid.substring(5)));
                        if(player!=null)player.sendSystemMessage(Component.literal(text));
                    });else ioFor(sid).execute(()->sendToSession(sid,text));
                });
        nextSample = 0;
        try { report.lifecycle(true,System.currentTimeMillis()); }
        catch (java.io.IOException e) { LOGGER.warn("[在线统计] 无法读取停服标记：{}",e.toString()); }

        groupNames = new com.kele.serverlink.system.GroupNames(dataDir);
        activeWhiteList = new ActiveWhiteList(dataDir.resolve("active_whitelist.json"));
        activeWhiteList.load();

        commandExecutor = new CommandExecutor(server);
        gameEventBroadcaster = new GameEventBroadcaster(config, this::broadcastNotice);
    }

    /** 启动后自动跑一次自检并写文件，方便面板服无人值守排查。 */
    /** 启动后自动跑一次自检并写文件，方便面板服无人值守排查。 */
    private void runStartupSelfTest() {
        if (!config.getBoolean("system.self_test.auto", false) || commandSystem == null) {
            return;
        }
        java.util.concurrent.CompletableFuture.delayedExecutor(2, java.util.concurrent.TimeUnit.SECONDS)
                .execute(() -> {
                    try {
                        String report = commandSystem.selfTestText();
                        Path file = McBridge.get().dataDir(serverInstance)
                                .resolve("config").resolve("keleserverlink").resolve("selftest-latest.txt");
                        java.nio.file.Files.createDirectories(file.getParent());
                        java.nio.file.Files.writeString(file, report, java.nio.charset.StandardCharsets.UTF_8);
                        LOGGER.info("[Kele] 启动自检已写入 {}", file.toAbsolutePath());
                    } catch (Exception e) {
                        LOGGER.warn("[Kele] 启动自检失败: {}", e.toString());
                    }
                });
    }

    /**
     * 播报到通知群（成就/死亡/进出共用）。
     *
     * <p>统一走 {@code notice_forward_groups}（留空回退 forward_group_ids
     * 再回退 group_ids），与旧插件的播报目标语义一致。
     */
    private void broadcastNotice(String message) {
        // **必须走 ioFor 分区**：成就/死亡事件在 MC 主线程触发，直接 sendToGroup
        // 是同步 HTTP（卡主线程，最长 15s）；且与聊天转发并发发同一个群会撞
        // msg_seq（官方要求同 msg_id 的 seq 递增，后到的小 seq 被拒 → 丢消息）。
        // 分区执行器同群串行，一处修复同时消掉两个问题（审查 C1/B1）。
        for (String sessionId : noticeSessions()) {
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
    }

    /**
     * OneBot 连接参数是否相对当前运行中的客户端发生了变化。
     *
     * <p>比对与构造时一致的四项：URL（host/port/path/ssl）与 token。
     * 任一变化都必须重建客户端 —— 它把这些存在 final 字段里。
     */
    private boolean oneBotConnectionParamsChanged() {
        if (oneBotClient == null) {
            return false;
        }
        String host = config.getString("connector.QQ.connection.host", "127.0.0.1");
        int port = config.getInt("connector.QQ.connection.port", 15630);
        String path = config.getString("connector.QQ.connection.path", "/ws");
        boolean useSsl = config.getBoolean("connector.QQ.connection.use_ssl", false);
        String url = (useSsl ? "wss" : "ws") + "://" + host + ":" + port + path;
        String token = config.getString("connector.QQ.connection.token", "");
        if (!url.equals(oneBotClient.getUrl())) {
            LOGGER.info("[Kele] OneBot 地址变化：{} -> {}", oneBotClient.getUrl(), url);
            return true;
        }
        if (!token.equals(oneBotClient.getAccessToken())) {
            LOGGER.info("[Kele] OneBot token 变化，需要重建连接");
            return true;
        }
        return false;
    }

    /**
     * 官方凭证（appid / secret / 沙箱开关）相对上次生效值是否变化。
     *
     * <p>热重载必须能感知这个：用户首次启动常常还没填 appid，之后补填再
     * 重载 —— 若只比 OneBot 参数就会判定「没变」而复用旧连接器，永远连不上。
     */
    private boolean officialParamsChanged() {
        String appid = config.getString("connector.QQ.connection.official.appid", "");
        String secret = config.getString("connector.QQ.connection.official.secret", "");
        boolean sandbox = config.getBoolean("connector.QQ.connection.official.use_sandbox", false);
        boolean changed = !appid.equals(lastOfficialAppid)
                || !secret.equals(lastOfficialSecret)
                || sandbox != lastOfficialSandbox;
        if (changed) {
            LOGGER.info("[Kele] 官方凭证变化：appid {} -> {}",
                    lastOfficialAppid.isEmpty() ? Lang.t("k.bc39e81fb9") : Lang.t("k.c35ce7c10a"),
                    appid.isEmpty() ? Lang.t("k.bc39e81fb9") : Lang.t("k.c35ce7c10a"));
        }
        return changed;
    }

    /** 按配置启动连接器。 */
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
                // 监听列表为空/未含该群 = 默认拒绝；仅个人管理员的命令
                // 放行（未配群时靠它自举，普通聊天不注入）
                String probe = stripLeadingMention(text);
                boolean adminCommand = probe != null
                        && probe.startsWith(config.getCommandPrefix())
                        && gatewayManager.isAdmin(platform, groupId, userId, true);
                if (!adminCommand) {
                    return;
                }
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
            boolean handled = commandSystem.execute(command, ctx, text -> {
                replied.set(true);
                replyToPlatform(ctx, text);
            });
            if (handled) return;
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
        // 私聊不注入全服（与 QQ 路径一致；TG/DC 私聊曾直达游戏聊天框）
        if (!isGroup) {
            return;
        }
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
                                sanitizeForGame(gname), showPrefix,
                                sanitizeForGame(displayName),
                                sanitizeForGame(plain), prefixColor));
            } catch (Exception e) {
                LOGGER.warn("[{}] 注入游戏失败: {}", platform, e.toString());
            }
        }
    }

    /**
     * 按配置启动连接器。
     *
     * @param previousMode 热重载前的模式；为 {@code null} 表示首次启动
     *        （无条件建连接器）。热重载时传入旧模式 —— <b>模式与连接参数
     *        都没变才复用</b>：旧实现无条件 stop+重建，后果是 ① 正在处理的
     *        命令回复拿到已停止的旧客户端（"OneBot 未连接"，回复丢失）；
     *        ② 事件线程里触发重连循环把重连线程打断（InterruptedException）。
     *        但**连接参数（host/port/path/token）改了必须重建** ——
     *        客户端把这些存在构造时的 final 字段里，复用等于改配置不生效
     *        （用户改了 token 却不重启服务器 → 永远 4001 循环）。
     */
    private void startConnector(String previousMode) {
        // 总开关：connector.QQ.enable = false → 完全不连 QQ（MC→QQ 也不再发送）。
        // 之前这个开关声明了但从未读取 —— 用户关掉 QQ 连接器仍然照连。
        if (!config.getBoolean("connector.QQ.enable", true)) {
            LOGGER.info("[Kele] connector.QQ.enable=false，跳过 QQ 连接");
            stopConnector();
            gateway = null;
            initCommands();
            return;
        }
        boolean modeChanged = previousMode == null || !previousMode.equals(mode);
        if (!modeChanged && gateway != null) {
            if (oneBotConnectionParamsChanged()) {
                LOGGER.info("[Kele] OneBot 连接参数已变化，重建连接器");
                modeChanged = true;
            } else if (officialParamsChanged()) {
                // 用户补填 appid/secret 后热重载：必须重建，否则一直用旧的
                // 「未配置」状态（真机验证：reload 后 status 仍显示未连接）
                LOGGER.info("[Kele] 官方凭证已变化，重建连接器");
                modeChanged = true;
            } else if (gateway != null && !gateway.isConnected()) {
                // 连接器存在但没连上（凭证曾缺失/网络故障）：重载时给一次重连机会
                LOGGER.info("[Kele] 当前连接器未连接，重载后重建");
                modeChanged = true;
            } else {
                LOGGER.info("[Kele] 连接模式与参数均未变（{}），复用现有连接器", mode);
            }
        }
        // **切到 ws 但凭证缺失时不要停旧连接器**：否则 startWsMode 因无凭证
        // 直接 return，gateway 还指向已被 stop 的旧连接器，收发全断且无法自恢复。
        // 保持旧模式继续跑，管理员修好凭证再 reload。
        boolean wsMissingCred = "ws".equals(mode)
                && (config.getString("connector.QQ.connection.official.appid", "").isEmpty()
                || config.getString("connector.QQ.connection.official.secret", "").isEmpty());
        if (modeChanged && wsMissingCred) {
            LOGGER.error("[Kele] 已选择 ws 模式但未配置 official.appid / secret，"
                    + "保持现有连接器继续运行；请补全凭证后重载。");
            modeChanged = false;   // 不切换：保留旧连接器与旧 mode 显示
        }
        if (modeChanged) {
            stopConnector();
            if ("ws".equals(mode)) {
                startWsMode();
            } else {
                startOneBotMode();
            }
        }
        // 命令系统依赖网关 —— 网关建好后再建，两种模式的命令行为一致
        initCommands();
    }

    /** 热重载全部：配置 → 连接器 → 投票系统（互斥，防并发重载双建连接器）。 */
    private void reloadAll() {
        synchronized (reloadLock) {
            reloadAllLocked();
        }
    }

    private void reloadAllLocked() {
        try {
            config.reload();
        } catch (Exception e) {
            LOGGER.error("[Kele] 重载读盘失败: {}", e.toString());
            throw new IllegalStateException(Lang.t("k.d14964125d") + e.getMessage(), e);
        }
        String previousMode = mode;
        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        boolean previousEmbedded = embeddedOneBot;
        embeddedOneBot = false;
        if ("onebot".equals(mode)) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            if (sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in")) {
                embeddedOneBot = true;
                mode = "ws";
            }
        }
        if (embeddedOneBot != previousEmbedded) {
            // 子模式变化：必须重建官方栈（事件路由不同）
            previousMode = null;
        }
        startConnector(previousMode);
        // 多通道：TG / DC 独立刷新
        startExtraPlatforms();
        // 投票：重读关键词与类型；**进行中的投票保留**（改配置不该让
        // 正在表决的票消失）
        if (voteSystem != null) {
            voteSystem.reload();
        }
        if (announcer != null) {
            announcer.reload();
        }
        LOGGER.info("[Kele] 配置已热重载（连接方式={}）", mode);
        if (gateway == null) {
            LOGGER.warn("[Kele] 重载后连接器未建立 —— 请检查配置：{}",
                    "ws".equals(mode) ? Lang.t("k.ee52654a23") : Lang.t("k.21960e83ca"));
        } else if (!gateway.isConnected()) {
            LOGGER.warn("[Kele] 重载后连接器尚未连上（会自行重试）；持续失败请看 keleserverlink.log");
        }
    }

    /** 启动 onebot 模式。 */
    private void startOneBotMode() {
        String host = config.getString("connector.QQ.connection.host", "127.0.0.1");
        int port = config.getInt("connector.QQ.connection.port", 15630);
        String path = config.getString("connector.QQ.connection.path", "/ws");
        boolean useSsl = config.getBoolean("connector.QQ.connection.use_ssl", false);
        String scheme = useSsl ? "wss" : "ws";
        String url = scheme + "://" + host + ":" + port + path;
        String token = config.getString("connector.QQ.connection.token", "");
        int reconnect = config.getInt("connector.QQ.connection.reconnect", 5);

        LOGGER.info("[Kele] onebot 模式：连接 {}", url);
        oneBotClient = new OneBotClient(url, token, reconnect,
                this::onOneBotEvent,
                new OneBotClient.StateListener() {
                    @Override
                    public void onConnected() {
                        onConnectorState(true, "");
                    }

                    @Override
                    public void onDisconnected(String reason) {
                        onConnectorState(false, reason);
                    }
                });
        gateway = new OneBotGateway(oneBotClient);
        // 注册到多通道管理器（v1.0.4）
        gatewayManager.register(gateway);
        oneBotClient.start();
    }

    /** 启动 ws 模式（官方直连）。 */
    private void startWsMode() {
        String appid = config.getString("connector.QQ.connection.official.appid", "");
        String secret = config.getString("connector.QQ.connection.official.secret", "");
        if (appid.isEmpty() || secret.isEmpty()) {
            LOGGER.error("[Kele] ws 模式需要配置 connector.QQ.connection.official.appid / secret");
            // **保留旧连接器**：热重载切到 ws 但凭证没配 —— 如果这里直接
            // 返回，调用方已把旧 OneBot 连接器停掉，gateway=null → 所有
            // 回复静默丢失、QQ 侧完全无响应（真机验证抓到）。回退 onebot
            // 模式继续跑，管理员能从 #状态/日志看到原因再修配置。
            if (gateway != null) {
                LOGGER.warn("[Kele] ws 凭证缺失，回退继续使用现有连接器（模式仍标记为 {}）", mode);
            }
            return;
        }
        wsTokenManager = new QQTokenManager(appid, secret);
        wsReplyPool = new QQReplyPool();
        // 沙箱环境：未发布的机器人必须用 sandbox 域名，否则收不到事件
        boolean useSandbox = config.getBoolean("connector.QQ.connection.official.use_sandbox", false);
        String apiBase = useSandbox
                ? QQOfficialClient.API_BASE_SANDBOX : QQOfficialClient.API_BASE_PROD;
        if (useSandbox) {
            LOGGER.info("[Kele] 使用沙箱环境（未发布机器人必须开这个）");
        }
        wsApi = new QQOfficialClient(wsTokenManager, wsReplyPool, apiBase);
        lastOfficialAppid = appid;
        lastOfficialSecret = secret;
        lastOfficialSandbox = useSandbox;
        // 虚拟号映射：openid ↔ 虚拟号/配置槽位（持久化到数据目录）
        idMapper = new IdMapper(McBridge.get().dataDir(serverInstance).resolve("config").resolve("keleserverlink").resolve("qq_official_ids.json"));
        idMapper.load();
        int intents = buildIntents();
        wsClient = new QQOfficialWSClient(wsApi, wsTokenManager, intents, wsReplyPool,
                this::onWsDispatch, this::onWsReady);
        if (embeddedOneBot) {
            // 内置转接器：复用官方协议栈，但对外表现为 OneBot 传输层。
            // 上层走 OneBotGateway（onebot 语义）→ EmbeddedGensokyo → 官方 API。
            embeddedGensokyo = new EmbeddedGensokyo(wsApi, idMapper, config, appid);
            gateway = new OneBotGateway(embeddedGensokyo);
            gatewayManager.register(gateway);
            LOGGER.info("[Kele] 内置官方转接器已启用（OneBot v11 → QQ 官方协议，进程内转换）");
            wsClient.connect();
            return;
        }
        WsGateway wsGateway = new WsGateway(wsClient, wsApi);
        // 发送方向的反查：配置形态群号 → openid（官方 API 只认 openid）
        // 先查槽位号（配置里填的真实群号）→ openid，再回退虚拟号映射：
        // 只调 toOpenid 会把真实群号原样当 openid 发给官方，报 40011028
        // （与 embedded 模式同源的缺陷，自查时发现 ws 这条路径漏了）
        wsGateway.setIdResolver(id -> {
            String bySlot = idMapper.openidOfSlot(id);
            return bySlot != null && !bySlot.isEmpty() ? bySlot : idMapper.toOpenid(id);
        });
        gateway = wsGateway;
        gatewayManager.register(gateway);
        wsClient.connect();
    }

    /**
     * 计算 intents 位。
     *
     * <p>官方平台下 {@code GROUP_AT_MESSAGE_CREATE} / {@code C2C_MESSAGE_CREATE}
     * 等**全部**属于 {@code GROUP_AND_C2C_EVENT (1<<25)}，需在开放平台开通
     * 「QQ群 / QQ单聊」能力后才会下发。
     */
    private int buildIntents() {
        int intents = 0;
        if (config.getBoolean("connector.QQ.connection.official.intents.group_at_messages", true)) {
            intents |= QQProtocol.INTENT_GROUP_AND_C2C_EVENT;
        }
        if (config.getBoolean("connector.QQ.connection.official.intents.c2c_messages", false)) {
            intents |= QQProtocol.INTENT_GROUP_AND_C2C_EVENT;
        }
        if (config.getBoolean("connector.QQ.connection.official.intents.direct_message", false)) {
            intents |= QQProtocol.INTENT_DIRECT_MESSAGE;
        }
        if (config.getBoolean("connector.QQ.connection.official.intents.guild_messages", false)) {
            intents |= QQProtocol.INTENT_GUILD_MESSAGES;
        }
        if (config.getBoolean("connector.QQ.connection.official.intents.interaction", false)) {
            intents |= QQProtocol.INTENT_INTERACTION;
        }
        return intents;
    }

    /** 停止连接器。 */
    private void stopConnector() {
        if (oneBotClient != null) {
            oneBotClient.stop();
            oneBotClient = null;
        }
        if (wsClient != null) {
            wsClient.disconnect();
            wsClient = null;
        }
        // 从多通道管理器注销（v1.0.4）
        gatewayManager.unregister("QQ");
    }

    // ------------------------------------------------------------------ //
    // 连接状态
    // ------------------------------------------------------------------ //

    private void onConnectorState(boolean connected, String reason) {
        if (connected) {
            LOGGER.info("[Kele] QQ 连接已建立");
        } else {
            LOGGER.warn("[Kele] QQ 连接断开：{}", reason);
        }
    }

    private void onWsReady(JsonObject payload) {
        LOGGER.info("[Kele] QQ 官方直连鉴权成功");
        // 把 bot 自身 openid 填进网关（onebot 模式由 get_login_info 提供，
        // 这里让两个模式的 getSelfId() 语义一致）
        if (gateway instanceof WsGateway && payload.has("user")
                && payload.get("user").isJsonObject()) {
            String botId = str(payload.getAsJsonObject("user"), "id", "");
            ((WsGateway) gateway).setSelfId(botId);
        }
    }

    // ------------------------------------------------------------------ //
    // QQ 事件入口
    // ------------------------------------------------------------------ //

    /**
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
        String who = userId.isEmpty() ? Lang.t("k.d725bb2edb") : ("QQ " + userId);
        ChatInjector.inject(ChatInjector.buildComponent(
                sanitizeForGame(groupId), false, Lang.t("k.ea12d8f880"),
                sanitizeForGame(who) + Lang.t("k.66b739ca65"), ""));
    }

    /** onebot 模式事件。 */
    private void onOneBotEvent(String postType, String eventType, JsonObject raw) {
        // 自己发出的消息（部分 OneBot 实现会上报 message_sent）→ 必须忽略，
        // 否则 QQ→MC→QQ→MC… 回声死循环。
        if ("message_sent".equals(postType)) {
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
        }
        if (!"group".equals(eventType) && !"private".equals(eventType)) {
            return;
        }
        boolean isGroup = "group".equals(eventType);

        // 消息去重：重投/重放同一 message_id 不重复执行命令/绑定
        String dedupId = str(raw, "message_id", "");
        if (!dedupId.isEmpty() && isDuplicateMessage("onebot:"
                + str(raw, "group_id", "") + ":" + str(raw, "user_id", "")
                + ":" + dedupId)) {
            return;
        }
        String groupId = str(raw, "group_id", "");
        String userId = str(raw, "user_id", "");
        String senderName = str(raw, "sender", "");
        // sender 是对象：取 nickname / card
        if (raw.has("sender") && raw.get("sender").isJsonObject()) {
            JsonObject sender = raw.getAsJsonObject("sender");
            String nickname = str(sender, "nickname", "");
            String card = str(sender, "card", "");
            senderName = !card.isEmpty() ? card : nickname;
        }

        // ---- 回声过滤（others.forward_other_bot）----
        // false（默认）→ 忽略机器人自身发出的消息，避免「QQ→MC→QQ」死循环。
        // true → 放行（用户明确要转发其他机器人的消息时）。
        if (!config.getBoolean("connector.QQ.others.forward_other_bot", false)) {
            String selfId = currentSelfId();
            if (!selfId.isEmpty() && selfId.equals(userId)) {
                LOGGER.debug("[Kele] 忽略机器人自身的消息（forward_other_bot=false）");
                return;
            }
        }

        List<Segment> segments = Segment.parseMessage(raw.get("message"));
        if (segments.isEmpty()) {
            return;
        }

        // 群内只处理 @机器人 或全量消息（按配置）
        String plain = toPlainText(segments);
        if (plain.isEmpty()) {
            return;
        }
        // ws 直连路径的正文也必须剥 § 颜色码：QQ 用户可发 §c§l 伪造游戏内
        // 彩色“管理员”字样（onebot 路径经 toPlainText 已剥，这里补对称）
        plain = com.kele.serverlink.util.ColorCodes.strip(plain);
        // 官方表情包的 XML 标签（<faceType=...>）不能原样进游戏
        plain = stripOfficialTags(plain);
        if (plain.isEmpty()) {
            return;
        }
        // 群消息按监听列表过滤（空=默认拒绝；个人管理员命令自举例外）
        if (isGroup && !shouldAcceptGroupMessage(groupId)
                && !isAdminCommandMessage(userId, plain)) {
            return;
        }

        handleQQMessage(isGroup, groupId, userId, senderName, plain, raw);
    }

    /**
     * 机器人自身 ID（缓存）。
     *
     * <p>OneBot 的 {@code get_login_info} 是一次 WS 动作往返，不能每条消息
     * 都查（每条消息多一次往返，高峰直接打满）；这里缓存，连接建立后
     * 后台刷新一次。
     */
    private volatile String cachedSelfId = "";

    /** 取机器人自身 ID（带缓存）。 */
    private String currentSelfId() {
        String cached = cachedSelfId;
        if (!cached.isEmpty()) {
            return cached;
        }
        if (gateway == null) {
            return "";
        }
        // 内置官方转接器：openid 形态的 bot 标识取不到真实 QQ 号，
        // 用配置里的 appid 作为 self_id（用于过滤自身消息）
        if (embeddedOneBot) {
            String appid = config.getString("connector.QQ.connection.official.appid", "");
            if (!appid.isEmpty()) {
                cachedSelfId = appid;
                return appid;
            }
        }
        try {
            String id = gateway.getSelfId();
            if (id != null && !id.isEmpty()) {
                cachedSelfId = id;
            }
            return cachedSelfId;
        } catch (Exception e) {
            // 取不到不影响主流程（下条消息再试）
            return "";
        }
    }

    /**
     * 群消息是否应当处理：检查监听群列表。
     *
     * <p>{@code group_ids} 是监听列表，{@code admin_group_ids} 里的群同样
     * 监听（管理群也是群，但群成员不再因此是管理员）。两者都为空 =
     * **默认拒绝所有群**（旧语义空=接受所有群）；未配群时仅个人
     * 管理员的命令可自举，见调用方。
     *
     * <p>调用前提：两种模式传入的 groupId 都已是<b>配置形态</b> ——
     * onebot 是真实群号；ws 经 IdMapper 归一化（槽位号 → 虚拟号）。
     * 早期版本在 ws 模式下直接比 openid 导致「配了监听列表的用户一条
     * 消息都收不到」（真机前事故），归一化落地后此坑已消除；
     * 新增 ID 形态时必须先归一化再进本判定。
     */
    private boolean shouldAcceptGroupMessage(String groupId) {
        List<String> listen = config.getIdList("connector.QQ.permissions.group_ids");
        List<String> admin = config.getIdList("connector.QQ.permissions.admin_group_ids");
        if (listen.isEmpty() && admin.isEmpty()) {
            return false; // 未配置 → 默认拒绝
        }
        return listen.contains(groupId) || admin.contains(groupId);
    }

    /**
     * 未监听群里的自举例外：仅个人管理员（admin_ids）的命令放行，
     * 普通聊天仍默认拒绝。未配 group_ids 时管理员靠它 #绑定群/查状态，
     * 不必先改配置文件重启；管理员本身已是可信身份，不构成放大。
     */
    private boolean isAdminCommandMessage(String userId, String plain) {
        if (commandSystem == null || plain == null) {
            return false;
        }
        String probe = stripLeadingMention(plain);
        return probe != null && probe.startsWith(config.getCommandPrefix())
                && commandSystem.isAdmin(userId, null);
    }

    /** 是否为纯数字串。 */
    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** ws 模式事件。 */
    private void onWsDispatch(String eventType, Integer seq, JsonObject payload, String eventId)
            throws Exception {
        boolean isGroup = "GROUP_AT_MESSAGE_CREATE".equals(eventType)
                || "GROUP_MESSAGE_CREATE".equals(eventType);
        boolean isC2c = "C2C_MESSAGE_CREATE".equals(eventType);
        if (!isGroup && !isC2c) {
            return;
        }

        String groupOpenid = str(payload, "group_openid", "");
        String userOpenid = str(payload, "author.id", "");
        if (userOpenid.isEmpty() && payload.has("author")) {
            userOpenid = str(payload.getAsJsonObject("author"), "id", "");
        }
        String msgId = str(payload, "id", "");
        // 消息去重（含 embedded 转接路径：它也经这里）：重投不重复执行
        String dedupKey = !msgId.isEmpty() ? "ws:" + msgId
                : (eventId != null && !eventId.isEmpty() ? "ws-event:" + eventId : "");
        if (isDuplicateMessage(dedupKey)) {
            return;
        }

        // 入池：用于被动回复（绕开主动消息限额）
        if (!msgId.isEmpty()) {
            wsReplyPool.add(isGroup ? groupOpenid : "c2c:" + userOpenid, msgId, eventId);
        }

        // 提取正文
        String plain = "";
        if (payload.has("content")) {
            plain = str(payload, "content", "");
        } else if (payload.has("message")) {
            JsonElement msg = payload.get("message");
            if (msg.isJsonPrimitive()) {
                plain = msg.getAsString();
            } else if (msg.isJsonObject()) {
                plain = str(msg.getAsJsonObject(), "content", "");
            }
        }
        // **解析 attachments**（官方把图片/语音/文件放在这里，不在 content 里）：
        // 不解析的话纯图片消息会因下面 plain.isEmpty() 被整条丢弃
        // （审查 A3：QQ 发图游戏里完全没反应）。输出格式与 onebot 路径的
        // toPlainText 保持一致（[图片] 或 CICode）。
        plain = appendAttachments(plain, payload);

        if (plain.isEmpty()) {
            return;
        }

        String displayName = "";
        if (payload.has("author") && payload.get("author").isJsonObject()) {
            JsonObject author = payload.getAsJsonObject("author");
            displayName = str(author, "member_openid", "");
            String nick = str(author, "username", "");
            if (!nick.isEmpty()) {
                displayName = nick;
            }
        }

        // ---- ws 模式 ID 归一化（id_map 等价实现）----
        // 下游（过滤/群名/绑定/命令）统一用「配置形态」的群号：
        // ① openid 已绑定配置槽位 → 用槽位真实群号（旧配置无感迁移）
        // ② 未绑定且配置全是纯数字槽位 → 尝试自动绑定（首次 @机器人 触发）
        // ③ 其余 → 用虚拟号（200000xxx）
        String groupId = groupOpenid;
        if (isGroup && idMapper != null) {
            String slot = idMapper.slotOfOpenid(groupOpenid);
            if (slot != null) {
                groupId = slot;
            } else {
                // 管理槽禁止自动绑（任意群抢占 = 全群管理员）
                List<String> slots =
                        config.getIdList("connector.QQ.permissions.group_ids");
                String bound = idMapper.autoBindSlot(groupOpenid, slots,
                        config.getIdList("connector.QQ.permissions.admin_group_ids"));
                groupId = bound != null ? bound : idMapper.toVirtualGroup(groupOpenid);
            }
        }
        // 用户 ID 统一映射成虚拟号（**群和私聊都要**）：
        // 旧实现只映射私聊，群里直接用 openid → 同一个人在群里和私聊是两个
        // 不同的 id，群里 #绑定 存的 openid、私聊 #我是谁 查的虚拟号，两边
        // 永远对不上（用户现象：「绑定功能不认」）。gensokyo 转接过来的
        // onebot 号之所以「很真」，正是因为它对所有场景给了同一个稳定号。
        String userId = userOpenid;
        if (idMapper != null) {
            userId = idMapper.toVirtualUser(userOpenid);
        }

        // ---- 内置官方转接器：官方事件 → OneBot v11 事件 → 上层 onebot 逻辑 ----
        // 转换在 EmbeddedGensokyo 内完成（真正的协议边界），这里只做转发 ——
        // 于是「内置转接器」与「外部 onebot 服务端」走同一条 onOneBotEvent 路径。
        if (embeddedOneBot && embeddedGensokyo != null) {
            JsonObject oneBotEvent = embeddedGensokyo.toOneBotEvent(eventType, payload, eventId);
            if (oneBotEvent != null) {
                onOneBotEvent("message",
                        str(oneBotEvent, "message_type", "group"), oneBotEvent);
            }
            return;
        }

        // 群消息按监听列表过滤（空=默认拒绝；个人管理员命令自举例外）
        if (isGroup && !shouldAcceptGroupMessage(groupId)
                && !isAdminCommandMessage(userId, plain)) {
            return;
        }

        handleQQMessage(isGroup, groupId, userId, displayName, plain, payload);
    }

    /**
     * 剥离开头的 @提及。
     *
     * <p>抄 gensokyo 的做法：它把 @机器人 的前缀在推给下游前就处理掉，所以
     * 下游永远看不到 @；我们两种模式都可能有残留（官方 @<openid>、
     * onebot @数字、CQ 码），所以统一在这里剥。
     *
     * @return 去掉开头 @提及后的文本（没有则原样返回）
     */
    private static String stripLeadingMention(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        int i = 0;
        // 跳过前导空白/零宽（官方偶尔带 \u200B）
        while (i < text.length() && isBlankOrInvisible(text.charAt(i))) {
            i++;
        }
        if (i >= text.length()) {
            return text;
        }
        char c = text.charAt(i);
        if (c != '@' && c != '＠') {
            return text;
        }
        // @ 之后：跳过非空白串（hex openid / QQ号 / 名字）
        int j = i + 1;
        while (j < text.length() && !isBlankOrInvisible(text.charAt(j))) {
            j++;
        }
        if (j - i - 1 < 2) {
            // 「@」后面不足 2 字符，不像提及
            return text;
        }
        // 跳过提及后的空白
        while (j < text.length() && isBlankOrInvisible(text.charAt(j))) {
            j++;
        }
        return text.substring(j);
    }

    /** 空白或不可见字符。 */
    private static boolean isBlankOrInvisible(char c) {
        return Character.isWhitespace(c)
                || Character.isSpaceChar(c)
                || c == '\u00A0' || c == '\u200B' || c == '\u200C'
                || c == '\u200D' || c == '\u2060' || c == '\uFEFF'
                || c == '\u3000';
    }

    /** 处理一条 QQ 消息（两种模式共用）。 */
    private void handleQQMessage(boolean isGroup, String groupId, String userId,
                                 String senderName, String plain, JsonObject raw) {
        // ---- 语言上下文 ----
        // 群里用 #语言 en_us 切过之后，这条消息及其触发的所有回复都要用
        // 该群的语言。放进 ThreadLocal 后，所有 Lang.t(key) 自动跟随，
        // 不会漏（实测过：手动传 langOf(groupId) 时 #状态 还是中文）。
        com.kele.serverlink.util.Lang.setContextLanguage(
                isGroup && commandSystem != null
                        ? commandSystem.langOf("QQ", groupId) : null);
        try {
            handleQQMessageInner(isGroup, groupId, userId, senderName, plain, raw);
        } finally {
            com.kele.serverlink.util.Lang.clearContextLanguage();
        }
    }

    private void handleQQMessageInner(boolean isGroup, String groupId, String userId,
                                      String senderName, String plain, JsonObject raw) {
        // ---- 排除用户（bound_notice.exclude_ids）----
        // 原版语义：这些用户（如 Q 群管家）的消息**完全忽略**，任何系统
        // 都不处理。必须放在最前面 —— 否则它们触发关键词/投票/绑定提醒。
        if (config.getIdList("system.bound_notice.exclude_ids").contains(userId)) {
            return;
        }
        String commandPrefix = config.getCommandPrefix();
        // 剥离开头的 @提及（抄 gensokyo 的处理：它推给下游前就去掉 @机器人）：
        // 官方 content 是 @<32位hex>，onebot 侧可能是 @数字 或 CQ:at 残留，
        // 形态不可枚举 —— 统一按「@ + 非空白串 + 空白」剥掉，再判定命令。
        String commandProbe = stripLeadingMention(plain);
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
        }

        // 控制台回显（原版 show_message_in_console / echo 系统的等价能力）：
        // 单 mod 没有「其他连接器」可转发，把 QQ 消息打到服务器控制台，
        // 让服主在终端就能看到群聊，不必切窗口
        if (config.getBoolean("Kele.show_message_in_console", false)) {
            String where = isGroup ? (Lang.t("k.ffc6b3b43a") + groupId) : Lang.t("k.d9c36b932e");
            LOGGER.info("[QQ消息] {} {}: {}", where, senderName, plain);
        }

        // ---- 违禁词拦截（在注入**之前**）----
        // 系统消息无法撤回（原版撤回协议只支持带签名的玩家聊天），
        // 所以策略是「先检查、后注入」：命中就不发。
        // 提示回复到**消息来源**（群里回群、私聊回私聊）——私聊时 groupId
        // 为空，sendToGroup("") 必失败。
        if (!isCommand && banWordSystem != null
                && config.getBoolean("system.ban_words.enable", false)) {
            String notice = banWordSystem.handle(plain);
            if (notice != null) {
                LOGGER.info("[违禁词] 拦截群 {} 的消息: {}", groupId, notice);
                asyncReply(isGroup, groupId, userId, notice);
                return;
            }
        }

        // ---- 关键词自动回复（同样按来源回复）----
        if (!isCommand && keyWordSystem != null
                && config.getBoolean("system.key_words.enable", true)) {
            String[] hit = keyWordSystem.match(plain);
            if (hit != null && !hit[1].isEmpty()) {
                asyncReply(isGroup, groupId, userId, hit[1]);
            }
        }

        // 绑定关系：QQ 号 → 游戏 ID（用绑定后的游戏名做显示名）
        BoundSystem.Player player = boundSystem.findByAccount("QQ", userId);
        String displayName = senderName;
        if (player != null) {
            displayName = player.displayName();
        }
        if (displayName == null || displayName.isEmpty()) {
            displayName = Lang.t("k.5183c0f532");
        }

        // ---- 命令不注入游戏（与旧插件行为一致）----
        // 管理员的 #执行 / #绑定 等指令进全服聊天框 = 管理动作当众泄露；
        // 命令交给命令系统后直接返回。
        if (isCommand) {
            handleCommand(isGroup, groupId, userId, displayName,
                    commandProbe.substring(commandPrefix.length()).trim());
            return;
        }

        // 记录最近活跃群（供 MC→QQ 在未配置转发群时回退）
        if (isGroup && groupId != null && !groupId.isEmpty()) {
            lastActiveGroupId = groupId;
        }

        // ---- 绑定提醒（bound_notice）----
        // 群成员发言但未绑定 → 提示一次（默认 10 分钟内不重复，防刷屏）。
        if (isGroup && config.getBoolean("system.bound_notice.enable", false)
                && boundSystem.findByAccount("QQ", userId) == null) {
            long now = System.currentTimeMillis();
            Long last = boundNoticeAt.get(userId);
            long cooldownMs = 10 * 60 * 1000L;
            if (last == null || now - last > cooldownMs) {
                // 超过 2048 条时清掉过期项（只是限频记录，清掉最多多发一次提示）
                if (boundNoticeAt.size() > 2048) {
                    boundNoticeAt.entrySet().removeIf(e -> now - e.getValue() > cooldownMs);
                }
                boundNoticeAt.put(userId, now);
                sendToGroup(groupId, Lang.t("k.84ffa6aaa4")
                        + Lang.t("k.0cba83c7c9") + commandPrefix + Lang.t("k.4800650619")
                        + Lang.t("k.8d47534b57"));
            }
        }

        // ---- 投票关键词（群内发起 / 表决 / 弃票）----
        // 位置在命令之后、注入之前：投票是「群内集体动作」，命中后自己
        // 回复结果，**不进游戏聊天框**（否则全服看到一串「同意」「反对」
        // 却不知在投什么）。原版同样在此处截断。
        if (voteSystem != null) {
            boolean adminForVote = commandSystem != null
                    && commandSystem.isAdmin(userId, isGroup ? groupId : null);
            // 用剥过 @ 的文本判定投票关键词：官方 content 以 @<openid> 开头，
            // 用原文则 startsWith(“同意”) 永远不匹配 → ws 模式投票全失效
            String voteReply = voteSystem.handleKeyword(
                    isGroup, groupId, userId, displayName, adminForVote, commandProbe);
            if (voteReply != null) {
                if (isGroup) {
                    sendToGroup(groupId, voteReply);
                } else {
                    sendToUser(userId, voteReply);
                }
                return;
            }
        }

        // ---- 私聊不注入游戏（隐私）----
        // 私聊是对话双方的私密内容，打进全服聊天等于公开。私聊只参与
        // 命令/关键词等系统（上面已处理），不进游戏聊天框。
        if (!isGroup) {
            return;
        }

        // 群名（自定义群名优先）
        //
        // 查找要**同时支持两种配法**：
        //   1) 配真实群号（1135458138）—— 用户直觉，官方模式下收到的却是虚拟号
        //   2) 配虚拟号（400xxxxxx）—— 能精确命中，但用户通常不知道号是多少
        // 所以先用 groupId 直接查；查不到就把 groupId 当虚拟号反查 openid，
        // 再由 openid 找到配置的槽位号（真实群号）再查一次。
        String groupName = groupNameFor(groupId);

        // ---- 注入 MC 前检查开关 ----
        // connector.minecraft.enable=false（不注入游戏）
        // connector.minecraft.enable_receive=false（不接收其他来源的转发）
        // 这两个开关之前在配置里声明了却从未读取 —— 用户关掉仍照样注入。
        if (!config.getBoolean("connector.minecraft.enable", true)
                || !config.getBoolean("connector.minecraft.enable_receive", true)) {
            return;
        }
        // native_chat.enable=false → 保留旧行为语义：不注入系统消息通道
        if (!config.getBoolean("connector.minecraft.native_chat.enable", true)) {
            return;
        }

        boolean showGroupPrefix = config.getBoolean("connector.minecraft.native_chat.show_group_prefix", true);
        String prefixColor = config.getString("connector.minecraft.native_chat.prefix_color", "");

        Component component = ChatInjector.buildComponent(
                sanitizeForGame(groupName), showGroupPrefix,
                sanitizeForGame(displayName), sanitizeForGame(plain), prefixColor);
        ChatInjector.inject(component);
    }

    /**
     * 处理 QQ 侧命令。
     *
     * <p>回复走**原路返回**（群里回群、私聊回私聊）—— 与旧插件行为一致。
     */
    private void handleCommand(boolean isGroup, String groupId, String userId,
                               String displayName, String command) {
        if (commandSystem == null || gateway == null) {
            return;
        }
        // 入口处一次性算好管理员身份（命令处理可能被并发调用，
        // 不在 CommandSystem 里用实例字段传状态）
        boolean admin = commandSystem.isAdmin(userId, isGroup ? groupId : null);
        CommandSystem.Context ctx = new CommandSystem.Context(isGroup, groupId, userId, displayName, admin);
        // **延迟提示**：有些命令要等（#检查更新 走 GitHub HTTP、#执行/#绑定
        // 要等主线程、#状态 要取登录信息），期间用户完全看不到反应会以为
        // mod 挂了。这里起一个 1.5 秒的一次性任务：如果到点还没产生任何
        // 回复，补一条「正在处理」。快命令在 1.5 秒内已回复，不会多发。
        java.util.concurrent.atomic.AtomicBoolean replied =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        java.util.concurrent.atomic.AtomicBoolean finished =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.ScheduledExecutorService hintSched = voteScheduler;
        if (hintSched != null) {
            try {
                // 异步线程不继承 QQ 事件线程的 ThreadLocal 语言 —— 提前按该群
                // 语言算好提示文本，否则延迟提示回退成全局中文（真机自查抓到）。
                final String hintText = Lang.tl(commandSystem.langOf("QQ", groupId), "k.b18ee93cd7");
                hintSched.schedule(() -> {
                    // 只有「命令还没结束」才提示：未知命令是同步回复的，
                    // 之前只判断 replied，导致先回「未知命令」再补一条
                    // 「正在查询」（真机看到的怪现象）。
                    if (!replied.get() && !finished.get()) {
                        asyncReply(isGroup, groupId, userId, hintText);
                    }
                }, 1500, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                // 调度失败（关服中）不影响命令本身
            }
        }
        boolean handled;
        try {
            handled = commandSystem.execute(command, ctx, text -> {
                replied.set(true);
                replyTo(ctx, text);
            });
        } finally {
            // 命令处理结束（无论快慢）→ 定时器不再补「正在查询」
            finished.set(true);
        }
        if (!handled) {
            // 未识别的子命令必须给反馈：以前一律静默（execute 返回 false 没人看），
            // 用户打错一个字就完全没响应，很容易误判成「mod 挂了」。
            String sub = command == null ? "" : command.trim();
            if (sub.length() > 20) {
                sub = sub.substring(0, 20) + "…";
            }
            asyncReply(isGroup, groupId, userId,
                    Lang.t("k.d95d2724eb") + config.getCommandPrefix() + sub + Lang.t("k.010020ab57")
                            + config.getCommandPrefix() + Lang.t("k.b24db2bedf"));
        }
    }

    /**
     * 把文本回复到命令来源。
     *
     * <p>群消息回群、私聊回私聊 —— 与来源一致，避免群里的命令被回私信。
     */
    private void replyTo(CommandSystem.Context ctx, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        List<Segment> segs = new ArrayList<>();
        segs.add(Segment.text(text));
        // 命令回复也走分区执行器：事件线程直接同步发会（a）占住单线程事件
        // 流水 15s（其后所有消息排队）；（b）与聊天转发并发发同群撞 msg_seq。
        // 私聊 key 用 "c2c:"+userId 归入对应分区。
        final String target = ctx.isGroup ? ctx.groupId : ("c2c:" + ctx.userId);
        final List<Segment> segsFinal = segs;
        ioFor(target).execute(() -> {
            try {
                if (ctx.isGroup) {
                    gateway.sendGroupMessage(ctx.groupId, segsFinal);
                } else {
                    gateway.sendPrivateMessage(ctx.userId, segsFinal);
                }
                sentOk.incrementAndGet();
            } catch (Exception e) {
                sentFail.incrementAndGet();
                LOGGER.warn("[Kele] 回复失败: {}", e.toString());
            }
        });
    }

    // ------------------------------------------------------------------ //
    // MC 事件入口
    // ------------------------------------------------------------------ //

    /** MC 聊天 → QQ。 */
    public void onServerChat(String rawText, String senderName) {
        var relayPool=reportIO;
        if(relayPool!=null && community!=null && rawText!=null && senderName!=null && !config.getString("system.community.shared_dir","").isBlank()
                && !rawText.startsWith(config.getCommandPrefix())) relayPool.execute(()-> {
            try {community.chat(senderName,rawText);} catch(Exception e){LOGGER.warn("[多服] 消息写入失败");}
        });
        // 尊重连接器总开关
        if (!config.getBoolean("connector.QQ.enable", true)
                || !config.getBoolean("connector.QQ.enable_send", true)) {
            return;
        }
        String text = rawText;
        if (text == null || text.isEmpty()) {
            return;
        }
        // 忽略命令（命令不进本事件，但保险起见过滤 / 开头）
        if (text.startsWith("/")) {
            return;
        }
        // **必须剥 MC 颜色码**：modded 服务器（Forge/NeoForge 生态）的聊天
        // 常带 § 格式码（其他插件注入的彩色聊天），原样转发到 QQ 会显示成
        // 乱码符号「§a」—— 旧插件同样在此方向做了剥离。
        text = ColorCodes.strip(text);
        if (text.isEmpty()) {
            return;
        }
        if (playerStats != null) {
            playerStats.incMessages(senderName);
        }
        // 消息模板（connector.QQ.chat_templates）：按权重随机选一条渲染。
        // 占位符：{display_name} = 源名称（如 Minecraft）/自定义群名，
        // {sender} = 玩家名。与旧插件模板语义一致。
        String sourceName = config.getString("connector.minecraft.source_name", "Minecraft");
        String message = renderChatTemplate(sourceName, senderName) + text;

        // 异步发送：绝不在主线程做 HTTP；按群分区并行（同群串行）
        final String finalMessage = message;
        for (String sessionId : forwardSessions()) {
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
    }

    /**
     * 渲染 MC→QQ 消息模板（{@code connector.QQ.chat_templates}）。
     *
     * <p>配置形态（与旧插件一致）是「模板字符串 → 权重」的有序列表：
     * <pre>
     * chat_templates:
     *   - "({display_name}) {sender}: ": 1
     *   - "[{display_name}] {sender}: ": 1
     * </pre>
     * 按权重随机选一条；配置为空或解析失败时回退 {@code [名字]: }。
     */
    private String renderChatTemplate(String displayName, String sender) {
        List<String> templates = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        Object raw = config.getRaw("connector.QQ.chat_templates", null);
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof Map) {
                    Map<?, ?> m = (Map<?, ?>) item;
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        String tpl = String.valueOf(e.getKey());
                        if (tpl.isEmpty()) {
                            continue;
                        }
                        templates.add(tpl);
                        int w = 1;
                        try {
                            w = (int) Double.parseDouble(String.valueOf(e.getValue()));
                        } catch (Exception ignored) {
                            w = 1;
                        }
                        weights.add(Math.max(w, 1));
                    }
                } else if (item != null) {
                    templates.add(String.valueOf(item));
                    weights.add(1);
                }
            }
        }
        if (templates.isEmpty()) {
            return "[" + sender + "]: ";
        }
        int total = 0;
        for (int w : weights) {
            total += w;
        }
        int pick = java.util.concurrent.ThreadLocalRandom.current().nextInt(Math.max(total, 1));
        int cumulative = 0;
        String chosen = templates.get(0);
        for (int i = 0; i < templates.size(); i++) {
            cumulative += weights.get(i);
            if (pick < cumulative) {
                chosen = templates.get(i);
                break;
            }
        }
        try {
            return chosen.replace("{display_name}", displayName).replace("{sender}", sender);
        } catch (Exception e) {
            return "[" + sender + "]: ";
        }
    }

    /**
     * 解析群在游戏内显示的名字。
     *
     * <p>优先级：{@code group_names.json}（{@code #设置群名} 设置）→
     * {@code custom_group_name} 配置（支持真实群号/虚拟号）→ 兜底 {@code QQ}。
     *
     * <p>兜底特意**不用群号**：官方模式下群号是虚拟的（400xxxxxx 之类），
     * 显示出来既不好看也让人误以为是真实群号（用户明确反馈「群号非常假」）。
     */
    private String groupNameFor(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return "QQ";
        }
        if (groupNames != null) {
            String n = groupNames.get(groupId);
            if (n != null && !n.isEmpty()) {
                return n;
            }
        }
        java.util.Map<String, Object> custom =
                config.getMap("connector.QQ.permissions.custom_group_name");
        if (!custom.isEmpty()) {
            Object v = custom.get(groupId);
            if (v == null && idMapper != null) {
                // 用户按真实群号配、但收到的是虚拟号时，反查一次
                String openid = idMapper.toOpenid(groupId);
                if (openid != null && !openid.isEmpty() && !openid.equals(groupId)) {
                    String slot = idMapper.slotOfOpenid(openid);
                    if (slot != null && !slot.isEmpty()) {
                        v = custom.get(slot);
                    }
                }
            }
            if (v != null && !String.valueOf(v).isEmpty()) {
                return String.valueOf(v);
            }
        }
        return "QQ";
    }

    /**
     * 转发目标群列表。
     *
     * <p>回退链：{@code forward_group_ids} → {@code group_ids} →
     * **最近收到消息的群**。最后这一级很重要：用户常常只填了 appid/secret
     * 就开始用（群里能收到消息），但游戏内聊天完全发不出去 —— 因为前两级
     * 都是空，日志里连发送尝试都没有（真机反馈「mc-qq 无法发送」）。
     */
    private List<String> forwardGroupIds() {
        List<String> ids = config.getIdList("connector.QQ.permissions.forward_group_ids");
        if (ids.isEmpty()) {
            ids = config.getIdList("connector.QQ.permissions.group_ids");
        }
        if (ids.isEmpty()) {
            String last = lastActiveGroupId;
            if (!last.isEmpty()) {
                return List.of(last);
            }
        }
        return ids;
    }

    /**
     * 发送到 QQ 群。
     *
     * <p>走统一网关门面 —— onebot 与 ws 两种模式的发送逻辑、错误提示、
     * 失败语义完全一致（上层不区分模式）。
     */
    /**
     * 异步回复（按会话分区）。
     *
     * <p>QQ 消息处理跑在**单线程事件执行器**上，里面同步发 HTTP（最长 15s
     * 超时）会把整条事件流水卡住 —— 其后所有群的消息排队，队列一满就开始
     * 丢消息（审查 A1/B2）。所以事件线程里一律用本方法，把发送丢到
     * {@code ioFor} 分区：同群/同用户 FIFO（msg_seq 与顺序都安全），跨群并行。
     */
    private void asyncReply(boolean isGroup, String groupId, String userId, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String key = isGroup ? groupId : ("c2c:" + userId);
        ioFor(key).execute(() -> {
            try {
                boolean ok = isGroup ? sendToGroup(groupId, text) : sendToUser(userId, text);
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

    private boolean sendToGroup(String groupId, String message) {
        QQGateway gw = gateway;
        if (gw == null) {
            LOGGER.warn("[Kele] QQ 网关未初始化，消息未发送");
            return false;
        }
        if (!gw.isConnected()) {
            LOGGER.warn("[Kele] QQ 未连接，消息未送达群 {}", groupId);
            return false;
        }
        try {
            List<Segment> segs = new ArrayList<>();
            segs.add(Segment.text(message));
            gw.sendGroupMessage(groupId, segs);
        } catch (Exception e) {
            LOGGER.warn("[Kele] 发送到群 {} 失败: {}", groupId, e.toString());
            return false;
        }
        return true;
    }
    /**
     * 发送到 QQ 用户（私聊）。
     *
     * <p>与 {@link #sendToGroup} 一样走统一网关门面 —— 两种模式行为一致。
     */
    private boolean sendToUser(String userId, String message) {
        QQGateway gw = gateway;
        if (gw == null) {
            LOGGER.warn("[Kele] QQ 网关未初始化，消息未发送");
            return false;
        }
        if (!gw.isConnected()) {
            LOGGER.warn("[Kele] QQ 未连接，消息未送达用户 {}", userId);
            return false;
        }
        try {
            List<Segment> segs = new ArrayList<>();
            segs.add(Segment.text(message));
            gw.sendPrivateMessage(userId, segs);
        } catch (Exception e) {
            LOGGER.warn("[Kele] 发送到用户 {} 失败: {}", userId, e.toString());
            return false;
        }
        return true;
    }

    /** 玩家进入。 */
    public void onPlayerLogin(String playerName) {
        recordVisit(playerName);
        // **统计必须放在通知开关之前**：关掉进出播报不代表不记在线时长，
        // 否则排行榜的在线时长会漏掉所有关闭播报的服务器
        String onlineName = playerName;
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
        }
        String name = playerName;
        if (isBotPlayer(name)) {
            return; // 假人（Carpet /bot 等）不播报，避免刷群
        }
        String msg = "[" + name + Lang.t("k.730b3181f7");
        // 进出播报跑在 MC 主线程，sendToGroup 是阻塞 HTTP —— 同步发会卡服
        // （与 onServerChat 同理），必须丢到 IO 线程；返回值接住以便统计
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                if (sendToGroup(groupId, msg)) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            });
        }
    }

    /** 玩家离开。 */
    public void onPlayerLogout(String playerName) {
        recordVisit(playerName);
        // 结算在线时长（同样在通知开关之前）
        String offlineName = playerName;
        Long startAt = loginTimes.remove(offlineName);
        if (startAt != null && playerStats != null) {
            long seconds = (System.currentTimeMillis() - startAt) / 1000L;
            if (seconds > 0) {
                playerStats.addOnlineSeconds(offlineName, seconds);
            }
        }
        if (!config.getBoolean("connector.minecraft.player_left_notice", true)) {
            return;
        }
        String name = playerName;
        if (isBotPlayer(name)) {
            return;
        }
                // ---- 延迟离开播报（player_notice_cooldown）----
        // 冷却 > 0 时延迟播报：玩家闪退/重连时先别报，冷却结束还没回来才发；
        // 重进时 onPlayerLogin 会取消这条待发播报（见 leaveAt.remove）。
        long leaveCooldownMs = config.getInt("connector.minecraft.player_notice_cooldown", 0) * 1000L;
        if (leaveCooldownMs > 0) {
            leaveAt.put(name, System.currentTimeMillis());
            java.util.concurrent.ScheduledExecutorService sched = voteScheduler;
            if (sched != null) {
                try {
                    // 消息文本在主线程按当前全局语言算好，避免异步线程拿到中文硬编码
                    final String leftMsg = "[" + name + Lang.t("k.7a4c34368a");
                    sched.schedule(() -> {
                        if (leaveAt.remove(name) != null) {
                            for (String g : noticeGroupIds()) {
                                sendToGroup(g, leftMsg);
                            }
                        }
                    }, leaveCooldownMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                    return;
                } catch (Exception e) {
                    LOGGER.warn("[Kele] \u5ef6\u8fdf\u79bb\u5f00\u64ad\u62a5\u8c03\u5ea6\u5931\u8d25: {}", e.toString());
                }
            }
            leaveAt.remove(name);
        }

String msg = "[" + name + Lang.t("k.7a4c34368a");
        // 同加入播报：不在主线程同步发 HTTP；统计接住返回值
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                if (sendToGroup(groupId, msg)) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            });
        }
    }

    /** 通知专用群列表（留空则用转发群）。 */
    private List<String> noticeGroupIds() {
        List<String> ids = config.getIdList("connector.QQ.permissions.notice_forward_groups");
        if (ids.isEmpty()) {
            ids = forwardGroupIds();
        }
        return ids;
    }

    /**
     * 玩家名是否命中假人模式（{@code bot_names_pattern}）。
     *
     * <p>Carpet 的 {@code /bot}、fakeplayer 等产生的假人进出会触发
     * PlayerLoggedInEvent / PlayerLoggedOutEvent —— 不过滤的话每次开关
     * 假人都往 QQ 群刷一条消息。配置缺省含 {@code .*bot.*}，与旧插件一致。
     */
    private boolean isBotPlayer(String name) {
        List<String> patterns = config.getStringList("connector.minecraft.bot_names_pattern");
        for (String pattern : patterns) {
            try {
                if (name.matches(pattern)) {
                    return true;
                }
            } catch (Exception e) {
                // 正则写坏只跳过该条，不中断
            }
        }
        return false;
    }

    /** 成就达成 → QQ（注册在具体子类 AdvancementEarnEvent 上）。 */
    public void onAdvancement(String playerName, String title, String namespace) {
        if (gameEventBroadcaster == null) {
            return;
        }
        if (isBotPlayer(playerName)) {
            return;
        }
        gameEventBroadcaster.onAdvancementData(playerName, title, namespace);
    }

    /** 玩家死亡 → QQ。 */
    public void onDeath(String playerName, String deathMessage) {
        if (gameEventBroadcaster == null) {
            return;
        }
        if (playerStats != null) {
            playerStats.incDeaths(playerName);
        }
        if (isBotPlayer(playerName)) {
            return;
        }
        gameEventBroadcaster.onDeathData(playerName, deathMessage);
    }

    // ------------------------------------------------------------------ //
    // 命令注册
    // ------------------------------------------------------------------ //

    /**
     * 注册游戏内 {@code /kele} 命令（需要 OP 权限等级 2）。
     *
     * <p>子命令：{@code help} / {@code reload} / {@code status}。
     * 早期版本只注册了根命令却提示「使用 /kele help」，用户照着敲会得到
     * 「Incorrect argument for command」（真机报错抓到）。
     */
    public void onRegisterCommands(com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        // 玩家工单使用独立命令，不降低 /kele 的 OP 权限；正文不经过聊天转发。
        for(String action:List.of("feedback","report","ticket")) {
            dispatcher.register(net.minecraft.commands.Commands.literal("kele"+action)
                .then(net.minecraft.commands.Commands.argument("message",com.kele.serverlink.core.McBridge.get().greedyArg())
                .executes(ctx->{
                    var source=ctx.getSource();var player=source.getPlayerOrException();
                    var pool=reportIO;if(pool==null || community==null)return 0;
                    String uuid=player.getUUID().toString();String username=player.getName().getString();
                    var actor=new CommandSystem.Context("Game",true,uuid,uuid,username,false);
                    String msg=com.kele.serverlink.core.McBridge.get().getStringArg(ctx,"message");
                    pool.execute(()->{
                        String answer=community.command(actor,action.equals("report")?"举报":action.equals("ticket")?"工单":"反馈",msg,(a,n)->false);
                        serverInstance.execute(()->source.sendSuccess(()->Component.literal(answer),false));
                    });return 1;
                })));
        }
        // 根节点不设权限：/kelemenu（及别名 /kele menu）对所有玩家开放（普通玩家只有反馈/工单菜单，
        // OP 是完整管理菜单）；其余子命令逐个 requires OP，不能靠根节点兜底。
        var root = com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("kele")
                .executes(ctx -> {
                    if (!com.kele.serverlink.core.McBridge.get().commandPermission().test(ctx.getSource())) {
                        ctx.getSource().sendSuccess(() -> Component.literal(
                                "/kelemenu · 打开反馈与工单菜单"), false);
                        return 1;
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            com.kele.serverlink.util.Lang.tl(
                                    com.kele.serverlink.util.Lang.current(), "kele.version",
                                    com.kele.serverlink.command.CommandSystem.VERSION)), false);
                    return 1;
                });

        // /kelemenu —— 主入口：OP 打开管理菜单，普通玩家打开反馈/工单菜单。
        // /kele menu 保留为别名。文字输入在铁砧名称栏完成。
        dispatcher.register(net.minecraft.commands.Commands.literal("kelemenu")
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (menuSystem == null) {
                        player.sendSystemMessage(Component.literal("菜单尚未初始化"));
                        return 0;
                    }
                    menuSystem.openMain(player);
                    return 1;
                }));
        root.then(net.minecraft.commands.Commands.literal("menu")
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (menuSystem == null) {
                        player.sendSystemMessage(Component.literal("菜单尚未初始化"));
                        return 0;
                    }
                    menuSystem.openMain(player);
                    return 1;
                }));

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("help")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission()).executes(ctx -> {
                    String v = com.kele.serverlink.command.CommandSystem.VERSION;
                    String L = com.kele.serverlink.util.Lang.current();
                    ctx.getSource().sendSuccess(() -> Component.literal(String.join("\n",
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.header", v),
                            "",
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.ver"),
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.help"),
                            "en_us".equals(L) ? "/kelemenu · Server management" : "/kelemenu · 配置、工单与白名单（普通玩家为反馈与工单）",
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.reload"),
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.status"),
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.lang"),
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.test"),
                            "en_us".equals(L) ? "Group: #help → #chart 6h | #help all" : "群里发送：#帮助 → #在线统计 6h ｜ #帮助 全部",
                            "",
                            com.kele.serverlink.util.Lang.tl(L, "kele.help.qq"))), false);
                    return 1;
                }));

        // /kele language <code> —— 切换全局默认语言（群内用 #语言）
        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("language")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission())
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            com.kele.serverlink.util.Lang.setLanguage("")), false);
                    return 1;
                })
                .then(com.mojang.brigadier.builder.RequiredArgumentBuilder
                        .<net.minecraft.commands.CommandSourceStack, String>argument(
                                "lang",
                                com.kele.serverlink.core.McBridge.get().wordArg())
                        .executes(ctx -> {
                            String code = com.kele.serverlink.core.McBridge.get().getStringArg(ctx, "lang");
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    com.kele.serverlink.util.Lang.setLanguage(code)), false);
                            return 1;
                        })));

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("reload")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission()).executes(ctx -> {
                    try {
                        reloadAll();
                        ctx.getSource().sendSuccess(
                                () -> Component.literal(Lang.t("k.f3e7ff4806")), false);
                    } catch (Exception e) {
                        ctx.getSource().sendFailure(
                                Component.literal(Lang.t("k.d202e6853c") + e.getMessage()));
                    }
                    return 1;
                }));

        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("status")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission()).executes(ctx -> {
                    String msg = Lang.t("k.87d4fe49d9") + mode
                            + (embeddedOneBot ? Lang.t("k.b69ef8d5f5") : "")
                            + Lang.t("k.1374af5db9") + (gateway != null && gateway.isConnected()
                            ? Lang.t("k.e648f8657a") : Lang.t("k.2a86085587"))
                            + Lang.t("k.eae3f34121") + (boundSystem == null ? 0 : boundSystem.size());
                    // v1.0.4：Telegram / Discord 固定显示（未启用也标出来，
                    // 避免用户以为漏检）
                    for (String p : new String[]{"Telegram", "Discord"}) {
                        var gw = gatewayManager.get(p);
                        boolean connected = gw != null && gw.isConnected();
                        boolean enabled = config.getBoolean(
                                "connector." + p + ".enable", false);
                        msg += "\n" + p + ": "
                                + (connected ? Lang.t("k.e648f8657a")
                                        : enabled ? Lang.t("k.2a86085587")
                                        : Lang.t("k.6f2a09a1b3"));
                    }
                    final String out = msg;
                    ctx.getSource().sendSuccess(() -> Component.literal(out), false);
                    return 1;
                }));

        // /kele test —— 一键自检（群里 #测试 的游戏内等价命令，v1.0.4）
        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("test")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission()).executes(ctx -> {
                    String out2 = commandSystem != null
                            ? commandSystem.selfTestText() : "配置系统未初始化";
                    final String msg2 = out2;
                    ctx.getSource().sendSuccess(() -> Component.literal(msg2), false);
                    return 1;
                }));

        // /kele setconfig <args...> —— 群里 #改配置 的游戏内等价命令（v1.0.4）
        // 1.20.1 命令树不序列化给客户端校验，直接用 Brigadier 原生贪婪参数。
        root.then(com.mojang.brigadier.builder.LiteralArgumentBuilder
                .<net.minecraft.commands.CommandSourceStack>literal("setconfig")
                .requires(com.kele.serverlink.core.McBridge.get().commandPermission())
                .then(com.mojang.brigadier.builder.RequiredArgumentBuilder
                        .<net.minecraft.commands.CommandSourceStack, String>argument(
                                "args",
                                com.kele.serverlink.core.McBridge.get().greedyArg())
                        .executes(ctx -> {
                            String args = com.mojang.brigadier.arguments.StringArgumentType
                                    .getString(ctx, "args");
                            String out = commandSystem != null
                                    ? commandSystem.handleEditConfigText(args)
                                    : "配置系统未初始化";
                            final String msg = out;
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                            return 1;
                        })));

        dispatcher.register(root);
    }

    // ------------------------------------------------------------------ //
    // 工具
    // ------------------------------------------------------------------ //

    private static String str(JsonObject obj, String key, String def) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return def;
        }
        JsonElement e = obj.get(key);
        try {
            return e.isJsonPrimitive() ? e.getAsString() : def;
        } catch (Exception ex) {
            return def;
        }
    }

    /**
     * 消息段 → 纯文本。
     *
     * <p>图片段处理（与旧插件 segments_to_plain_text 的 cicode 模式一致）：
     * <ul>
     *   <li>{@code chat_image: true} → {@code [[CICode,url=...,name=...]]}，
     *       装了 ChatImage / AtomChat 的客户端**直接渲染成图片**；</li>
     *   <li>否则 → {@code [图片:说明]} 占位文本。</li>
     * </ul>
     *
     * <p><b>公网 URL 优先</b>：CICode 由**客户端** mod 解析，必须用客户端
     * 能访问的地址；本地 {@code file:///} 路径只有同机客户端能读，无 url
     * 时才兜底（与旧插件 _image_source 同语义）。
     */
    /**
     * 清理官方富媒体的 XML 残片。
     *
     * <p>官方表情包（marketface）会在 content 里塞
     * {@code <faceType=6,faceId="0",ext="base64...">} 这种标签，
     * 原样转发到游戏里就是一大串乱码（用户实测）。这里替换成
     * 「[表情包]」占位；其它残缺标签直接去掉。
     */
    public static String stripOfficialTags(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String s = text.replaceAll("<faceType=[^<>]*>", Lang.t("k.e3deaa051b"));
        // 兜底：去掉其它 <xxx> 形式的标签（不跨越尖括号，避免误伤 <3 这类文本）
        s = s.replaceAll("<[a-zA-Z][^<>]*>", "");
        return s;
    }

    /**
     * 把官方消息里的 {@code attachments} 追加到正文。
     *
     * <p>官方群聊/单聊的图片、语音、视频、文件都放在 {@code attachments}
     * 数组里，{@code content} 可能为空 —— 不解析的话纯图片消息会被
     * 「正文为空」判定整条丢弃（QQ 发图游戏里完全没反应）。
     *
     * <p>输出与 {@link #toPlainText} 的 onebot 路径保持一致：
     * {@code chat_image} 开 → CICode（客户端装 ChatImage 可直接显示），
     * 关 → {@code [图片]} 占位。
     */
    private String appendAttachments(String plain, JsonObject payload) {
        if (payload == null || !payload.has("attachments")
                || !payload.get("attachments").isJsonArray()) {
            return plain;
        }
        boolean chatImage = config.getBoolean("connector.minecraft.chat_image", false);
        StringBuilder add = new StringBuilder();
        for (JsonElement el : payload.getAsJsonArray("attachments")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject a = el.getAsJsonObject();
            String type = str(a, "content_type", "");
            String url = str(a, "url", "");
            String filename = str(a, "filename", "");
            if (type.startsWith("image")) {
                if (chatImage && !url.isEmpty()) {
                    add.append("[[CICode,url=").append(url).append(",name=")
                            .append(filename.isEmpty() ? Lang.t("k.2fdc9df132") : filename).append("]]");
                } else if (!url.isEmpty()) {
                    // 可点击标记：注入层会渲染成 [图片] 按钮，点击打开浏览器
                    add.append("\u27E6IMG\u27E7").append(url).append("\u27E6/IMG\u27E7");
                } else {
                    add.append(Lang.t("k.f8266a3d4f"));
                }
            } else if (type.startsWith("voice") || type.startsWith("audio")) {
                add.append(Lang.t("k.78386002f0"));
            } else if (type.startsWith("video")) {
                add.append(Lang.t("k.f357e1ea01"));
            } else if (!type.isEmpty()) {
                // 文件等：给个占位，避免消息被吞
                add.append(filename.isEmpty() ? Lang.t("k.50b6141211") : Lang.t("k.f0bfd794ea") + filename + "]");
            }
        }
        if (add.length() == 0) {
            return plain;
        }
        return plain.isEmpty() ? add.toString() : plain + " " + add;
    }

    private String toPlainText(List<Segment> segments) {
        boolean chatImage = config.getBoolean("connector.minecraft.chat_image", false);
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            switch (s.type) {
                case "text":
                    sb.append(s.getText());
                    break;
                case "image": {
                    if (chatImage) {
                        String url = imageSource(s);
                        String name = sanitizeImageName(s, Lang.t("k.2fdc9df132"));
                        sb.append("[[CICode,url=").append(url).append(",name=").append(name).append("]]");
                    } else {
                        String imgUrl = imageSource(s);
                        if (imgUrl != null && !imgUrl.isEmpty()
                                && (imgUrl.startsWith("http://") || imgUrl.startsWith("https://"))) {
                            // 可点击标记（注入层渲染成按钮）
                            sb.append("\u27E6IMG\u27E7").append(imgUrl).append("\u27E6/IMG\u27E7");
                        } else {
                            String imgName = sanitizeImageName(s, "");
                            sb.append(imgName.isEmpty() ? Lang.t("k.f8266a3d4f") : Lang.t("k.f6300377a2") + imgName + "]");
                        }
                    }
                    break;
                }
                case "face": {
                    // QQ 表情是图片，游戏里看不到 —— 转成中文描述（原版
                    // qq_emoji_map 的等价实现）。未知表情码降级为通用标记。
                    String emoji = com.kele.serverlink.util.QQEmoji.describe(s.getFaceId());
                    sb.append(emoji == null ? Lang.t("k.cce6045d2b") : emoji);
                    break;
                }
                case "record":
                    sb.append(Lang.t("k.78386002f0"));
                    break;
                case "video":
                    sb.append(Lang.t("k.f357e1ea01"));
                    break;
                case "at": {
                    // at 目标：绑定的玩家显示**游戏名**（未绑定显示原 id），
                    // 与旧插件 array_to_rtext 的 _get_player_name 语义一致
                    String target = s.getTarget();
                    String display = target;
                    BoundSystem.Player player =
                            boundSystem.findByAccount("QQ", target);
                    if (player != null) {
                        display = player.displayName();
                    }
                    sb.append("@").append(display == null || display.isEmpty()
                            ? Lang.t("k.7ebe7200fc") : display);
                    break;
                }
                default:
                    break;
            }
        }
        return ColorCodes.strip(sb.toString()).trim();
    }

    /** 图片段取显示源：公网 url 优先，file 路径兜底转 file URI。 */
    private static String imageSource(Segment s) {
        com.google.gson.JsonElement urlEl = s.data.get("url");
        String url = urlEl == null || urlEl.isJsonNull() ? "" : urlEl.getAsString();
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return url;
        }
        com.google.gson.JsonElement fileEl = s.data.get("file");
        String file = fileEl == null || fileEl.isJsonNull() ? "" : fileEl.getAsString();
        if (file.startsWith("http://") || file.startsWith("https://")) {
            return file;
        }
        if (!file.isEmpty()) {
            String norm = file.replace('\\', '/');
            while (norm.startsWith("/")) {
                norm = norm.substring(1);
            }
            if (!norm.startsWith("file:")) {
                norm = "file:///" + norm;
            }
            return norm;
        }
        return url;
    }

    /** 图片说明（summary 优先，剥掉 CICode 的方括号保留字）。 */
    private static String sanitizeImageName(Segment s, String def) {
        com.google.gson.JsonElement sumEl = s.data.get("summary");
        String summary = sumEl == null || sumEl.isJsonNull() ? "" : sumEl.getAsString();
        summary = summary == null ? "" : summary.replace("[", "").replace("]", "").trim();
        return summary.isEmpty() ? def : summary;
    }
}
