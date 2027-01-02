package com.kele.serverlink.command;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonObject;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.qq.QQGateway;
import com.kele.serverlink.system.BoundSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * QQ 侧命令系统。
 *
 * <p>命令前缀来自配置（{@code Kele.command_prefix}，默认 {@code #}）。
 *
 * <p><b>两模式一致性</b>：本类只依赖 {@link QQGateway} 门面，
 * **不判断当前是 onebot 还是 ws 模式**。官方平台缺的能力（成员列表、
 * 改群名片）由门面的 {@code supportsMemberList()} /
 * {@code setGroupCard()} 明确表达，命令层据此给出提示 —— 这样两种模式
 * 的命令行为、提示文案、失败语义完全一致。
 */
public final class CommandSystem {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Cmd");

    /**
     * ConsoleTee 捕获状态（与文件桥接并存）。
     *
     * <p>文件桥接负责执行命令；QB 等插件的输出走 server.say() →
     * MC stdout → ConsoleTee（JVM 内部 hook，不受面板前缀影响）。
     */
    /** MCDR 回传发送的有界执行器（消息洪泛时丢弃而非 OOM）。 */
    private static final java.util.concurrent.ExecutorService ASYNC_SEND =
            new java.util.concurrent.ThreadPoolExecutor(2, 2, 0L,
                    java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(128),
                    r -> {
                        Thread t = new Thread(r, "KeleServerLink-McdrSend");
                        t.setDaemon(true);
                        return t;
                    },
                    new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());

    private volatile String consoleCaptureGroup;
    private volatile long consoleCaptureUntil;
    private final StringBuilder consoleCaptureBuf = new StringBuilder();

    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */
    public static final String PLATFORM_QQ = "QQ";

    /** 命令执行上下文。 */
    public static final class Context {
        /** 平台标识（QQ / Telegram / Discord）—— 绑定系统按平台分组。 */
        public final String platform;
        /** 是否群聊。 */
        public final boolean isGroup;
        /** 群标识。 */
        public final String groupId;
        /** 用户标识（onebot: QQ 号；ws: openid）。 */
        public final String userId;
        /** 用户显示名。 */
        public final String displayName;
        /** 发起者是否管理员（入口处一次性算好 —— 命令处理可能被并发调用，
         * 不用实例字段传状态）。 */
        public final boolean isAdmin;

        public Context(String platform, boolean isGroup, String groupId, String userId,
                       String displayName, boolean isAdmin) {
            this.platform = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
            this.isGroup = isGroup;
            this.groupId = groupId;
            this.userId = userId;
            this.displayName = displayName == null ? "" : displayName;
            this.isAdmin = isAdmin;
        }

        /** 兼容旧构造（默认 QQ 平台）。 */
        public Context(boolean isGroup, String groupId, String userId, String displayName,
                       boolean isAdmin) {
            this(PLATFORM_QQ, isGroup, groupId, userId, displayName, isAdmin);
        }

        /** 绑定系统用的平台名。 */
        public String bindPlatform() {
            return platform;
        }
    }

    private java.util.function.BiConsumer<Context,String> chart;
    public void setChart(java.util.function.BiConsumer<Context,String> callback) { chart = callback; }

    private volatile com.kele.serverlink.system.Community community;
    private volatile java.util.function.Consumer<String> syncRole;
    public void setCommunity(com.kele.serverlink.system.Community service,java.util.function.Consumer<String> sync) {
        community=service;syncRole=sync;
    }
    private boolean approvePlayer(Context ctx,String account,String name) {
        if(!config.getBoolean("system.bound.enable",true) || !config.getBoolean("system.bound.whitelist_add_with_bound",false)
                || whitelistManager==null || !name.matches("[A-Za-z0-9_]{3,16}")) return false;
        String pattern=config.getString("system.bound.player_name_pattern","");
        try {
            if(!pattern.isEmpty() && !name.matches(pattern)) return false;
        } catch (Exception e) {
            LOGGER.warn("[绑定] player_name_pattern 正则无效，已按默认正则校验: {}", e.toString());
        }
        synchronized(boundSystem) {
            if(boundSystem.findByName(name)!=null || boundSystem.findByAccount(ctx.bindPlatform(),account)!=null) return false;
            boolean existed=whitelistManager.isWhitelisted(name);
            if(!existed && !whitelistManager.addPlayer(name)) return false;
            if(boundSystem.bind(ctx.bindPlatform(),account,name,false)==null) {
                if(!existed) whitelistManager.removePlayer(name);
                return false;
            }
            if("Discord".equals(ctx.platform) && syncRole!=null) syncRole.accept(account);
            return true;
        }
    }
    private final YamlConfig config;
    private final BoundSystem boundSystem;
    private volatile QQGateway gateway;

    /** 是否仍绑定当前 config/boundSystem 实例（服务器重启换实例时须重建）。 */
    public boolean uses(YamlConfig cfg, BoundSystem bound) {
        return this.config == cfg && this.boundSystem == bound;
    }

    /** 热重载换连接器时更新网关（复用本实例保留群语言/MCDR 桥接等状态）。 */
    public void setGateway(QQGateway gateway) {
        this.gateway = gateway;
    }
    /** 多通道网关管理器（v1.0.4）。 */
    private final com.kele.serverlink.gateway.ChatGatewayManager gatewayManager;
    /** 白名单管理（可为 null —— 服务器尚未就绪时）。 */
    private volatile com.kele.serverlink.whitelist.WhitelistManager whitelistManager;
    /** 违禁词系统。 */
    private volatile com.kele.serverlink.system.BanWordSystem banWordSystem;
    /** 关键词系统。 */
    private volatile com.kele.serverlink.system.KeyWordSystem keyWordSystem;
    /** 定时广播 / 卡顿告警（Announcer）。 */
    private volatile com.kele.serverlink.system.Announcer announcer;

    /** 添加定时广播的交互向导。 */
    private volatile com.kele.serverlink.system.AnnounceWizard announceWizard;

    /** 注入向导（#广播 添加 用）。 */
    public void setAnnounceWizard(com.kele.serverlink.system.AnnounceWizard w) {
        this.announceWizard = w;
    }

    /**
     * 各群的语言（群内 #语言 en_us 切换）。
     *
     * <p>按群保存而不是全局：同一个 bot 服务多个群时，不同群可能需要
     * 不同语言。游戏内 {@code /kele language} 改的是全局默认语言。
     *
     * <p><b>持久化</b>：存进 {@code config.yml}（{@code Kele.language} 与
     * {@code Kele.group_languages}），重启后保留（用户要求）。
     * 现在可以安全写 config.yml —— v1.0.2 起有配置迁移机制：值会被保留，
     * 注释会自动更新到新版说明。
     */
    private final java.util.Map<String, String> groupLanguages =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 从 config.yml 加载各群语言（启动时调用一次）。
     *
     * <p>存 {@code Kele.group_languages}（群号 → 语言代码）。
     */
    public void loadLanguagesFromConfig() {
        groupLanguages.clear();
        try {
            Object raw = config.getRaw("Kele.group_languages", null);
            if (!(raw instanceof java.util.Map)) {
                return;
            }
            int n = 0;
            for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) raw).entrySet()) {
                String v = String.valueOf(e.getValue());
                if (!v.isEmpty() && com.kele.serverlink.util.Lang.available().contains(v)) {
                    groupLanguages.put(String.valueOf(e.getKey()), v);
                    n++;
                }
            }
            if (n > 0) {
                LOGGER.info("[语言] 已加载 {} 个群的语言设置", n);
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取群语言设置失败（已忽略）：{}", e.toString());
        }
    }

    /** 读一个配置项（供主类接语言持久化用）。 */
    public String configString(String path, String def) {
        return config.getString(path, def);
    }

    /** 写一个配置项并保存（供主类接语言持久化用）。 */
    public void setConfigString(String path, String value) {
        config.set(path, value);
        try {
            config.save();
        } catch (Exception e) {
            LOGGER.warn("[配置] 保存 {} 失败：{}", path, e.toString());
        }
    }

    /** 取该群的语言（没有则用全局默认）。 */
    public String langOf(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        return groupLanguages.getOrDefault(groupId, com.kele.serverlink.util.Lang.current());
    }

    /**
     * 取某平台某群的语言（v1.0.4 多通道）。
     *
     * <p>键统一用「平台:群号」，不同平台的同名 id 彻底隔离；
     * QQ 平台兼容 v1.0.3 的旧键（纯群号），升级不丢设置。
     */
    public String langOf(String platform, String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        String key = langKey(platform, groupId);
        String v = groupLanguages.get(key);
        if (v != null) {
            return v;
        }
        if (PLATFORM_QQ.equals(platform)) {
            String legacy = groupLanguages.get(groupId);
            if (legacy != null) {
                return legacy;
            }
        }
        return com.kele.serverlink.util.Lang.current();
    }

    /** 语言分组键：平台:群号。 */
    public static String langKey(String platform, String groupId) {
        String plat = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
        return plat + ":" + (groupId == null ? "" : groupId);
    }

    /** 设置该群的语言（并写进 config.yml 持久化）。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId == null || groupId.isEmpty() || lang == null || lang.isEmpty()) {
            return;
        }
        groupLanguages.put(groupId, lang);
        saveLanguages();
    }

    /**
     * 把各群语言写进 config.yml。
     *
     * <p>用 {@code config.set(...)} + {@code config.save()}。save() 会用
     * MiniYaml 重写整个文件（丢注释）—— 但 v1.0.2 起有迁移机制：下次启动
     * 会用新模板重建并把值带回，注释自动更新到新版说明。
     */
    private void saveLanguages() {
        try {
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, String> e : groupLanguages.entrySet()) {
                map.put(e.getKey(), e.getValue());
            }
            config.set("Kele.group_languages", map);
            config.save();
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存群语言设置失败：{}", e.toString());
        }
    }

    /** 注入 Announcer（供 #广播 列表 / 立即 使用）。 */
    public void setAnnouncer(com.kele.serverlink.system.Announcer a) {
        this.announcer = a;
    }

    /** 群显示名（group_names.json）。 */
    private volatile com.kele.serverlink.system.GroupNames groupNames;
    /** 待办系统。 */
    private volatile com.kele.serverlink.system.TodoSystem todoSystem;
    /** MC 命令执行（**不需要 RCON**）。 */
    private volatile com.kele.serverlink.mc.CommandExecutor commandExecutor;
    /** ws 模式虚拟号映射（可为 null —— onebot 模式不需要）。 */
    private volatile com.kele.serverlink.ws.IdMapper idMapper;
    /** 投票系统（可为 null —— 未初始化时命令给出提示）。 */
    private volatile com.kele.serverlink.vote.VoteSystem voteSystem;
    /** 玩家统计（排行榜数据源）。 */
    private volatile com.kele.serverlink.system.PlayerStats playerStats;
    /** 启动指令。 */
    private volatile com.kele.serverlink.system.StartupCommands startupCommands;
    /** 配置检验。 */
    private volatile com.kele.serverlink.system.ConfigChecker configChecker;
    /** 配置编辑（v1.0.4：群里/私聊直接改 config.yml）。 */
    private volatile com.kele.serverlink.system.ConfigEditor configEditor;

    /** 注入配置编辑。 */
    public void setConfigEditor(com.kele.serverlink.system.ConfigEditor editor) {
        this.configEditor = editor;
    }
    /** 活跃白名单。 */
    private volatile com.kele.serverlink.system.ActiveWhiteList activeWhiteList;

    /** 注入活跃白名单。 */
    public void setActiveWhiteList(com.kele.serverlink.system.ActiveWhiteList w) {
        this.activeWhiteList = w;
    }

    /** 注入启动指令。 */
    public void setStartupCommands(com.kele.serverlink.system.StartupCommands s) {
        this.startupCommands = s;
    }

    /** 注入配置检验。 */
    public void setConfigChecker(com.kele.serverlink.system.ConfigChecker c) {
        this.configChecker = c;
    }

    /** 注入玩家统计。 */
    public void setPlayerStats(com.kele.serverlink.system.PlayerStats stats) {
        this.playerStats = stats;
    }

    /** 注入投票系统。 */
    public void setVoteSystem(com.kele.serverlink.vote.VoteSystem voteSystem) {
        this.voteSystem = voteSystem;
    }
    /** 服务器实例（供查询用）。 */
    private volatile net.minecraft.server.MinecraftServer server;

    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway) {
        this(config, boundSystem, gateway, null);
    }

    /** 多通道构造（v1.0.4）。 */
    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway,
                         com.kele.serverlink.gateway.ChatGatewayManager gatewayManager) {
        this.config = config;
        this.boundSystem = boundSystem;
        this.gateway = gateway;
        this.gatewayManager = gatewayManager;
    }

    /** 设置白名单管理器。 */
    public void setWhitelistManager(com.kele.serverlink.whitelist.WhitelistManager manager) {
        this.whitelistManager = manager;
    }

    /** 设置违禁词系统。 */
    public void setBanWordSystem(com.kele.serverlink.system.BanWordSystem system) {
        this.banWordSystem = system;
    }

    /** 出站发送统计（成功数 / 失败数），由主类注入。 */
    private volatile java.util.function.LongSupplier sentOkSupplier;
    private volatile java.util.function.LongSupplier sentFailSupplier;

    /** 注入出站发送统计（供 #状态 展示，排查丢消息）。 */
    public void setSendStats(java.util.function.LongSupplier ok,
                             java.util.function.LongSupplier fail) {
        this.sentOkSupplier = ok;
        this.sentFailSupplier = fail;
    }

    /** 设置群名存储。 */
    public void setGroupNames(com.kele.serverlink.system.GroupNames names) {
        this.groupNames = names;
    }

    /** 设置关键词系统。 */
    public void setKeyWordSystem(com.kele.serverlink.system.KeyWordSystem system) {
        this.keyWordSystem = system;
    }

    /** 设置待办系统。 */
    public void setTodoSystem(com.kele.serverlink.system.TodoSystem system) {
        this.todoSystem = system;
    }

    /** 设置 MC 命令执行器。 */
    public void setCommandExecutor(com.kele.serverlink.mc.CommandExecutor executor) {
        this.commandExecutor = executor;
    }

    /** 设置服务器实例（供 #玩家列表 / #TPS 直接读内存，不需要 RCON）。 */
    public void setServer(net.minecraft.server.MinecraftServer server) {
        this.server = server;
    }

    /** 设置 ws 模式虚拟号映射。 */
    public void setIdMapper(com.kele.serverlink.ws.IdMapper mapper) {
        this.idMapper = mapper;
    }

    /**
     * 高风险通用命令名（短名容易和别的插件撞车）。
     *
     * <p>这些名字（如「状态」「在线」「列表」「执行」「帮助」）在任何 MC
     * 群里都可能被别的插件占用。两边都响应同一条消息时，用户会收到两份
     * 互不相干的回复（真机反馈：模组状态和服务器状态串在一起）。
     *
     * <p>处理方式：短名形式需要显式开启
     * {@code Kele.command_allow_short}（默认开启，保持兼容）；
     * 关闭后这些命令只能用命名空间形式 {@code #kele 状态} 调用，
     * 彻底不会和别的插件撞名。
     */
    private static final java.util.Set<String> GENERIC_COMMANDS = java.util.Set.of(
            "状态", "status", "在线", "online", "列表", "list", "执行", "execute",
            "帮助", "help", "测试", "test", "自检", "玩家列表", "playerlist",
            "语言", "language", "lang", "广播", "broadcast", "排行", "rank",
            "排行榜", "投票", "vote", "待办", "todo", "反馈", "举报", "申请",
            "通过", "拒绝", "回复", "结单", "工单回复", "工单结单", "命令列表",
            "commands", "cmds");

    /** 命令前缀。 */
    public String getPrefix() {
        return config.getCommandPrefix();
    }

    /**
     * 执行一条命令。
     *
     * @param command 命令文本（已去掉前缀）
     * @param ctx     上下文
     * @param reply   回复回调（把文本发回来源）
     * @return 是否已处理
     */
    public boolean execute(String command, Context ctx, java.util.function.Consumer<String> reply) {
        // **语言上下文**：命令在 QQ 事件线程里执行（不是消息处理线程），
        // ThreadLocal 不会自动带过来 —— 这里显式设一次，保证命令产生的
        // 所有文案都跟随该群的语言（实测：#状态 还是中文）。
        // 保存外层可能已设的群语言：命令结束后要**恢复**而非清空，否则外层
        // （handleQQMessage）后续文案会回退到全局语言（真机自查抓到）。
        String prevLang = com.kele.serverlink.util.Lang.peekContextLanguage();
        com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.platform, ctx.groupId));
        try {
            return executeInner(command, ctx, reply);
        } finally {
            com.kele.serverlink.util.Lang.setContextLanguage(prevLang);
        }
    }

    private boolean executeInner(String command, Context ctx,
                                 java.util.function.Consumer<String> reply) {
        if (command == null) {
            return false;
        }
        String cmd = command.replace('　',' ').trim();
        // **命名空间形式**：{@code #kele 状态} / {@code #kele.状态}。
        // 群里有别的插件时短名（#状态、#在线…）极易和对方撞名，一条消息
        // 收到两份互不相干的回复（真机反馈）。命名空间形式天然不撞名。
        String ns = config.getCommandNamespace();
        String stripped = stripNamespace(cmd, ns);
        if (ns != null && !ns.isBlank() && !config.isShortCommandAllowed() && stripped.equals(cmd)) {
            return false;
        }
        cmd = stripped;
        cmd = switch (cmd) {
            case "菜单", "怎么玩", "新手", "?", "？" -> "帮助";
            case "谁在线", "在线人数", "有谁在线" -> "在线";
            // 注意：**不要**把「服务器状态 / 卡不卡」映射到「状态」。
            // 「状态」是**模组状态**（连接方式、机器人、TPS、出站统计），
            // 和别的插件的「服务器状态」不是一回事。beta1 把两者混在一起，
            // 导致群里的 #status 同时触发模组状态和服务器状态两条回复
            // （真机反馈：新加的相近命令名把模组状态和服务器状态串一起了）。
            case "服务器状态" -> "状态图";
            case "卡不卡" -> "TPS";
            case "我的绑定" -> "我是谁";
            case "在线走势", "在线曲线", "人数曲线" -> "在线统计";
            case "今日在线" -> "在线统计 今天";
            case "昨日在线" -> "在线统计 昨天";
            default -> cmd;
        };
        if (cmd.isEmpty()) {
            reply.accept(helpTextFor(ctx.groupId));
            return true;
        }

        // 拆第一个词作为子命令
        int space = cmd.indexOf(' ');
        String sub = space < 0 ? cmd : cmd.substring(0, space);
        String args = space < 0 ? "" : cmd.substring(space + 1).trim();

        // ---- group_admin：群指令仅限管理员 ----
        // 原版语义：配置为 true 时，群里只有管理员能发指令。
        // 例外保留「帮助 / klsl」：否则普通群员被拒绝后完全不知道怎么回事，
        // 群里也没人解释 —— 这两条是纯信息展示，无副作用。
        if (ctx.isGroup && !ctx.isAdmin
                && config.getBoolean("Kele.group_admin", false)
                && !sub.equals("帮助") && !sub.equals("help")
                && !sub.equals("klsl") && !sub.equals("项目信息")) {
            reply.accept(Lang.t("k.1f34b654b0"));
            return true;
        }

        // ---- 卡顿告警阈值（#告警 阈值 <tps> <mspt>）----
        if ("告警".equals(sub) || "lag".equals(sub)) {
            if (!ctx.isAdmin) {
                reply.accept(Lang.t("k.0a218a2ed6"));
                return true;
            }
            String a = args == null ? "" : args.trim();
            // 开关：#告警 开启/关闭（SWITCHABLE 里登记了告警 → lag_alert.enable）
            // 原本这个分支无条件 return，导致开关永远到不了 handleSystemSwitch。
            if (a.equals("开启") || a.equals("关闭") || a.equals("on") || a.equals("off")
                    || a.equals("enable") || a.equals("disable")) {
                String sw = handleSystemSwitch("告警", args, ctx);
                if (sw != null) {
                    reply.accept(sw);
                }
                return true;
            }
            if (a.isEmpty() || a.equals("列表") || a.equals("查看") || a.equals("list")) {
                double curTps = config.getDouble("system.lag_alert.tps_threshold", 17.0);
                double curMs = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
                boolean on = config.getBoolean("system.lag_alert.enable", true);
                reply.accept(Lang.t("lag.title",
                        on ? Lang.t("lag.on") : Lang.t("lag.off"), curTps, curMs));
                return true;
            }
            String[] pp = a.split("\\s+");
            if (pp.length >= 3 && pp[0].equals("阈值")) {
                try {
                    double tps = Double.parseDouble(pp[1]);
                    double ms = Double.parseDouble(pp[2]);
                    config.set("system.lag_alert.tps_threshold", tps);
                    config.set("system.lag_alert.tick_ms_threshold", ms);
                    try {
                        config.save();
                    } catch (Exception se) {
                        LOGGER.warn("[告警] 保存配置失败：{}", se.toString());
                    }
                    if (announcer != null) {
                        try {
                            announcer.reload();
                        } catch (Exception ignored) {
                        }
                    }
                    reply.accept(Lang.t("lag.set", tps, ms));
                } catch (NumberFormatException ne) {
                    reply.accept(Lang.t("lag.badnum"));
                }
            } else {
                reply.accept(Lang.t("lag.usage"));
            }
            return true;
        }

        // ---- 定时广播（#广播 列表 / #广播 立即 [序号]）----
        // 必须在 handleSystemSwitch 之前拦截，否则「列表/立即」会被当成
        // 非法的开启/关闭参数。
        if ("广播".equals(sub) || "定时消息".equals(sub)) {
            String arg = args == null ? "" : args.trim();
            if (arg.isEmpty() || arg.equals("列表") || arg.equals("list")
                    || arg.equals("查看")) {
                reply.accept(announcer == null ? Lang.t("k.b7ee06e9e3")
                        : announcer.describe());
                return true;
            }
            if (arg.equals("添加") || arg.equals("新增") || arg.equals("add")) {
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.e6c07558dc"));
                    return true;
                }
                if (announceWizard == null) {
                    reply.accept(Lang.t("k.a009843128"));
                    return true;
                }
                reply.accept(announceWizard.begin(ctx.groupId, ctx.userId));
                return true;
            }
            if (arg.startsWith(Lang.t("k.a628eb4b6d")) || arg.startsWith("del")) {
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.e79f926b68"));
                    return true;
                }
                String num = arg.replaceAll("\\D+", "");
                if (num.isEmpty()) {
                    reply.accept(Lang.t("k.e4cc6c7b85"));
                    return true;
                }
                reply.accept(announcer == null ? Lang.t("k.b7ee06e9e3")
                        : announcer.removeAt(Integer.parseInt(num)));
                return true;
            }
            if (arg.equals("取消") || arg.equals("cancel")) {
                reply.accept(announceWizard == null ? Lang.t("k.a009843128")
                        : announceWizard.cancel(ctx.groupId, ctx.userId));
                return true;
            }
            if (arg.startsWith(Lang.t("k.8838274873")) || arg.startsWith("send")
                    || arg.startsWith(Lang.t("k.5576e6597c"))) {
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.f369e936cd"));
                    return true;
                }
                String num = arg.replaceAll("\\D+", "");
                int idx = 1;
                if (!num.isEmpty()) {
                    try {
                        idx = Integer.parseInt(num);
                    } catch (NumberFormatException ignored) {
                        idx = 1;
                    }
                }
                reply.accept(announcer == null ? Lang.t("k.b7ee06e9e3")
                        : announcer.triggerNow(idx));
                return true;
            }
            // 其它参数（开启/关闭）交给下面的开关逻辑
        }

        // ---- 系统开关命令（原版每个系统都支持「<系统名> 开启/关闭」）----
        String switchReply = handleSystemSwitch(sub, args, ctx);
        if (switchReply != null) {
            reply.accept(switchReply);
            return true;
        }

        switch (sub) {
            case "全服状态": case "申请": case "反馈": case "举报": case "工单":
                reply.accept(community==null?"社区服务初始化中":community.command(ctx,sub,args,(account,name)->approvePlayer(ctx,account,name)));
                return true;
            // 工单管理动作（通过/拒绝/回复/结单）：只在**指定管理群**且
            // **管理员**可用。命令名很通用，开放给所有群会抢占其他插件或
            // 系统的同名命令（真机反馈：新加的工单命令和别的插件串了）。
            case "通过": case "拒绝": case "工单回复": case "工单结单": {
                if(community==null){reply.accept("社区服务初始化中");return true;}
                String staffGroup=config.getString("system.community.staff_session","");
                // 未绑管理群时降级本地模式：管理员个人名单在任意已授权群可处理。
                boolean staffHere=ctx.isGroup && (staffGroup.isBlank()
                        || staffGroup.equals(ctx.platform+":"+ctx.groupId));
                if(!staffHere||!ctx.isAdmin){
                    reply.accept("工单管理命令只能由管理员使用（绑了管理群时需在管理群里发）。");
                    return true;
                }
                String action=switch(sub){
                    case "通过" -> "通过";
                    case "拒绝" -> "拒绝";
                    case "工单回复" -> "回复";
                    default -> "结单";
                };
                reply.accept(community.command(ctx,action,args,(account,name)->approvePlayer(ctx,account,name)));
                return true;
            }
            case "同步身份组":
                if(!"Discord".equals(ctx.platform) || syncRole==null || config.getString("system.community.discord_role","").isBlank()) reply.accept("请先配置 Discord 身份组。");
                else {syncRole.accept(ctx.userId);reply.accept("已提交同步请求，请检查 Discord 身份组。");}
                return true;
            case "绑定":
            case "bind":
                if(!ctx.isAdmin && config.getBoolean("system.community.approval",false)) {
                    reply.accept("本服开启了审核，请发送："+getPrefix()+"申请 Steve 申请理由");return true;
                }
                return handleBind(args, ctx, reply);
            case "解绑":
            case "unbind":
                return handleUnbind(args, ctx, reply);
            case "绑定列表":
            case "列表":
            case "list":
                return handleList(ctx, reply);
            case "我是谁":
            case "whoami":
                return handleWhoAmI(ctx, reply);
            case "重载配置":
            case "reload":
                return handleReload(ctx, reply);
            case "klsl":
            case "项目信息":
                reply.accept(projectInfoText());
                return true;
            case "测试":
            case "test":
            case "自检":
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.0a218a2ed6"));
                    return true;
                }
                return handleSelfTest(reply);
            case "设置群名":
            case "群名":
                return handleSetGroupName(args, ctx, reply);
            case "状态图": case "性能统计": case "性能图": case "perf": case "查玩家": case "档案": case "profile":
                if (!ctx.isGroup || chart==null || !config.getBoolean("system.online_report.enable",true)) {
                    reply.accept("请在已启用统计的群中查询。");return true;
                }
                if(sub.equals("状态图")) chart.accept(ctx,"@status");
                else if(sub.equals("性能统计") || sub.equals("性能图") || sub.equals("perf")) chart.accept(ctx,"@perf "+args);
                else if(!args.matches("[A-Za-z0-9_.-]{1,40}")) reply.accept(getPrefix()+"查玩家 Steve");
                else chart.accept(ctx,"@player "+args);
                return true;
            case "周报":
                if(ctx.isGroup && chart!=null && config.getBoolean("system.online_report.enable",true)) chart.accept(ctx,"@week");
                else reply.accept("请在启用统计的群中使用。");
                return true;
            case "在线统计": case "人数统计": case "在线图": case "chart":
                boolean english = "en_us".equals(langOf(ctx.platform,ctx.groupId));
                if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isBlank())
                    reply.accept(english ? "Send this command in a group." : "请在要接收图片的群里使用这条命令。");
                else if (chart == null || !config.getBoolean("system.online_report.enable",true))
                    reply.accept(english ? "Enable system.online_report.enable first." : "请管理员开启 system.online_report.enable 后重载配置。");
                else chart.accept(ctx,args.startsWith("@")?"?":args);
                return true;
            case "帮助":
            case "help":
                String language = langOf(ctx.platform,ctx.groupId);
                String p = usagePrefix();
                boolean en = "en_us".equals(language);
                String guide = switch (args) {
                    case "全部", "all" -> helpText(language);
                    case "统计", "在线统计", "chart" -> en ? "#chart (24h)\n#chart 6h\n#chart today\n#chart yesterday\n#chart 7d\n#chart 12-20 12-25" : "橙色为关服，空白是无记录。曲线按时段取平均，峰值取实际采样。默认 24 小时，最多 90 天。\n#在线统计 6h\n#在线统计 今天\n#在线统计 昨天\n#在线统计 7d\n#在线统计 12-20 12-25";
                    case "管理", "admin" -> en ? "Admin · #test → #configcheck → #reload\n#安装插件 · #mcdr !!klsl check\n#help all" : "管理员｜先 #自检 → #配置检验 → 修改后 #重载配置\n群管理：#关键词 列表 · #违禁词 列表\n服管理：#广播 添加 · #告警 · #启动指令\n更新：#安装插件 → 重启 MCDR → #mcdr !!klsl check\n#帮助 全部 查看所有命令";
                    default -> en ? "Getting started\n#bind Steve → #whoami\n#online · #status · #chart 6h\n#rank · #待办 · #投票\n#commands → all commands\n#help chart · #help admin · #help all" : "新手菜单｜把 Steve 换成游戏名\n① "+(config.getBoolean("system.community.approval",false)?"#申请 Steve 理由":"#绑定 Steve")+" → #我是谁\n② 查服：#在线 · #状态 · #在线统计 6h\n#性能统计 24h · #查玩家 Steve\n③ 群活动：#排行 · #待办 列表 · #投票\n#周报 · #全服状态 · #反馈 内容 · #工单 编号\n④ 切换语言：#语言 en_us\n#命令列表 查看全部命令 · #帮助 统计 · #帮助 管理 · #帮助 全部";                };
                reply.accept(guide.replace("#",p));
                return true;
            case "命令列表":
            case "commands":
            case "cmds":
                return handleCommandList(ctx, args, reply);
            case "语言":
            case "language":
            case "lang":
                return handleLanguage(args, ctx, reply);
            case "状态":
            case "status":
                // 群聊也只返回模组状态，服务器报表由「状态图」单独触发。
                return handleStatus(ctx, reply);
            case "违禁词":
                return handleBanWord(args, ctx, reply);
            case "关键词":
                return handleKeyWord(args, ctx, reply);
            case "待办":
                return handleTodo(args, ctx, reply);
            case "排行":
            case "排行榜":
            case "rank":
                return handleRank(args, ctx, reply);
            case "启动指令":
            case "startup":
                if (startupCommands == null) {
                    reply.accept(Lang.t("k.469877268c"));
                    return true;
                }
                reply.accept(startupCommands.handleCommand(args, ctx.isAdmin));
                return true;
            case "改配置":
            case "改设置":
            case "setconfig":
            case "config":
                return handleEditConfig(args, ctx, reply);
            case "配置检验":
            case "configcheck":
                if (configChecker == null) {
                    reply.accept(Lang.t("k.40d6fd3b11"));
                    return true;
                }
                // 会暴露连接配置的存在性（appid/secret 是否填写等），限管理员
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.334cb04163"));
                    return true;
                }
                reply.accept(configChecker.report());
                return true;
            case "未绑定":
            case "unbound":
                return handleUnbound(ctx, reply);
            case "活跃白名单":
            case "activewhitelist":
                if (activeWhiteList == null) {
                    reply.accept(Lang.t("k.4d3094ec80"));
                    return true;
                }
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.db44bf8ce7"));
                    return true;
                }
                reply.accept(activeWhiteList.handleCommand(args));
                return true;
            case "检查更新":
            case "update": {
                if (!ctx.isAdmin) {
                    reply.accept(Lang.t("k.0a218a2ed6"));
                    return true;
                }
                // mod 自带检查（按日期/MD5，见 UpdateChecker）
                String msg = new com.kele.serverlink.system.UpdateChecker()
                        .checkByDate(config).message();
                // 追加 MCDR 插件引导（插件有完整的检查更新逻辑）：
                // 桥接连通 → 群里一键执行；不连通 → 给 MCDR 手动步骤
                // 只在「发现更新」时追加引导；「已是最新」不打扰
                boolean isLatest = msg.startsWith(Lang.t("k.ed01ab702d"))
                        || msg.startsWith(Lang.t("k.d5880941dc"))
                        || msg.startsWith(Lang.t("k.715933b905"))
                        || msg.startsWith(Lang.t("k.634537f25c"))  // 版本号回退路径的"已是最新"
                        || msg.startsWith(Lang.t("k.2a7b86ee7c")); // "当前版本 v…"（本地更新）
                if (!isLatest) {
                    msg += bridgeReady()
                            ? Lang.t("update.bridge.ok")
                            : Lang.t("update.bridge.off");
                }
                reply.accept(msg);
                return true;
            }
            case "投票":
            case "vote":
                if (voteSystem == null) {
                    reply.accept(Lang.t("k.a13ab6c95d"));
                    return true;
                }
                reply.accept(voteSystem.handleCommand(args, ctx.isAdmin, ctx.groupId, ctx.platform));
                return true;
            case "绑定群":
                return handleBindGroupAuto(ctx, reply);
            case "绑群":
            case "群绑定":
                return handleBindGroup(args, ctx, reply);
            case "解绑群":
                return handleUnbindGroup(args, ctx, reply);
            case "玩家列表":
            case "在线玩家":
            case "在线":
            case "online":
                return handlePlayerList(ctx, reply);
            case "TPS":
            case "tps":
                return handleTps(ctx, reply);
            case "执行":
            case "execute":
                return handleExecute(args, ctx, reply);
            case "mcdr":
            case "MCDR":
                return handleMcdr(args, ctx, reply);
            case "安装插件":
            case "安装桥接插件":
            case "installplugin":
                return handleInstallPlugin(args, ctx, reply);
            case "拉取更新":
            case "下载更新":
            case "检查更新并拉取":
            case "更新并拉取":
            case "pull":
                return handlePullUpdate(ctx, reply);
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ //
    // 群槽位绑定（ws 模式：#绑群 / #解绑群，旧插件等价实现）
    // ------------------------------------------------------------------ //

    /**
     * 自动绑定当前群：{@code #绑定群}（不需要参数）。
     *
     * <p>与 {@code #绑群 <群号>} 的区别：那个要手动填群号，这个直接拿
     * **当前群的虚拟号/openid** 去查/建立映射，并告诉用户绑到了哪个配置群号。
     * 官方模式（内置转接器 / ws 直连）下群号是虚拟的，用户根本不知道该填什么，
     * 这个命令就是给他们用的。
     */
    private boolean handleBindGroupAuto(Context ctx, java.util.function.Consumer<String> reply) {
        if (idMapper == null) {
            reply.accept(Lang.t("k.a0af78bc49"));
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept(Lang.t("k.f2eba8d467"));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.3c09f617b9"));
            return true;
        }
        // 当前群标识可能是：配置槽位号 / 虚拟群号
        String openid = idMapper.toOpenid(ctx.groupId);
        if (openid == null || openid.isEmpty() || openid.equals(ctx.groupId)) {
            openid = idMapper.openidOfSlot(ctx.groupId);
        }
        if (openid == null || openid.isEmpty()) {
            reply.accept(Lang.t("k.9736e67730")
                    + Lang.t("k.a215a4cf36"));
            return true;
        }
        String slot = idMapper.slotOfOpenid(openid);
        if (slot != null) {
            reply.accept(Lang.t("k.4c1c6ddec3") + slot + "\n"
                    + Lang.t("k.9c00580688"));
            return true;
        }
        // 未绑定：自动占一个空槽位。**管理槽禁止自动绑**（任意群抢占
        // 管理槽 = 全群管理员），管理槽只能管理员手动 #绑群 指定。
        java.util.List<String> slots =
                config.getIdList("connector.QQ.permissions.group_ids");
        String bound = idMapper.autoBindSlot(openid, slots,
                config.getIdList("connector.QQ.permissions.admin_group_ids"));
        if (bound == null) {
            reply.accept(Lang.t("k.1973f4fae9")
                    + Lang.t("k.ae9f13faf5"));
            return true;
        }
        reply.accept(Lang.t("k.3aca93014f") + bound);
        return true;
    }

    /**
     * 手动绑定当前群到指定号槽位：{@code #绑群 <群号>}。
     *
     * <p>仅管理员、仅群内可用（把「当前群」绑到指定槽位）。自动绑定
     * 按「第一个空槽位」分配，多群迁移时绑错一个后面全错位 —— 手动
     * 指定是刚需。onebot 模式不需要（真实群号天然对应），提示不支持。
     */
    private boolean handleBindGroup(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (idMapper == null) {
            reply.accept(Lang.t("k.a0af78bc49"));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.3c09f617b9"));
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept(Lang.t("k.afd4bafd6e"));
            return true;
        }
        if (args.isEmpty()) {
            java.util.Map<String, String> bindings = idMapper.slotBindings();
            StringBuilder sb = new StringBuilder(Lang.t("k.5476ee1399"));
            if (bindings.isEmpty()) {
                sb.append(Lang.t("k.60202b79a9"));
            } else {
                for (java.util.Map.Entry<String, String> e : bindings.entrySet()) {
                    sb.append("· ").append(e.getKey()).append(" ← ").append(e.getValue()).append('\n');
                }
            }
            reply.accept(sb.toString().trim());
            return true;
        }
        String slot = args.split("\\s+")[0];
        // ctx.groupId 是配置形态（槽位号/虚拟号），IdMapper 里槽位表存的是
        // openid —— 必须先归一化，否则会把虚拟号当 openid 写进槽位表，
        // 之后所有发往该槽位的消息都报 40011028（审查发现）。
        String openidForSlot = idMapper.toOpenid(ctx.groupId);
        if (openidForSlot == null || openidForSlot.isEmpty()
                || openidForSlot.equals(ctx.groupId)) {
            String bySlot = idMapper.openidOfSlot(ctx.groupId);
            openidForSlot = (bySlot == null || bySlot.isEmpty()) ? openidForSlot : bySlot;
        }
        // **终检**（审查确认）：两个回退都失败时 openidForSlot 仍是原文
        // （虚拟号/槽位号）。把它写进槽位表，之后发往该槽位的消息会把
        // 非 openid 值发给官方 → 40011028。没有真实映射就明确拒绝。
        if (openidForSlot == null || openidForSlot.isEmpty()
                || openidForSlot.equals(ctx.groupId)) {
            reply.accept(Lang.t("k.aa63072f24")
                    + Lang.t("k.c4b0b921a2"));
            return true;
        }
        String bound = idMapper.bindSlotManually(openidForSlot, slot);
        if (bound == null) {
            reply.accept(Lang.t("k.edae24525c") + slot + Lang.t("k.945f4f18b1"));
            return true;
        }
        reply.accept(Lang.t("k.5c562d4842") + bound);
        return true;
    }

    /** 解除当前群的槽位绑定：{@code #解绑群}。 */
    private boolean handleUnbindGroup(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (idMapper == null) {
            reply.accept(Lang.t("k.a0af78bc49"));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.b3dd242763"));
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept(Lang.t("k.53d67ef159"));
            return true;
        }
        // 同 #绑群：先归一化成 openid（unbindSlot 内部按 openid 匹配）
        String openidUnbind = idMapper.toOpenid(ctx.groupId);
        if (openidUnbind == null || openidUnbind.isEmpty()
                || openidUnbind.equals(ctx.groupId)) {
            String bySlot2 = idMapper.openidOfSlot(ctx.groupId);
            openidUnbind = (bySlot2 == null || bySlot2.isEmpty()) ? openidUnbind : bySlot2;
        }
        if (openidUnbind == null || openidUnbind.isEmpty()
                || openidUnbind.equals(ctx.groupId)) {
            reply.accept(Lang.t("k.4db50f015d"));
            return true;
        }
        boolean ok = idMapper.unbindSlot(openidUnbind);
        reply.accept(ok ? Lang.t("k.1d0d9ad373") : Lang.t("k.4db50f015d"));
        return true;
    }

    // ------------------------------------------------------------------ //
    // MC 侧查询（不需要 RCON）
    // ------------------------------------------------------------------ //

    /** 在线玩家列表。 */
    private boolean handlePlayerList(Context ctx, java.util.function.Consumer<String> reply) {
        if (server == null) {
            reply.accept(Lang.t("k.e3337854d6"));
            return true;
        }
        java.util.List<String> players = com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
        if (players.isEmpty()) {
            reply.accept(Lang.t("k.d9f1aa0bf4"));
            return true;
        }
        reply.accept(Lang.t("k.461c213a06") + players.size() + "/" + com.kele.serverlink.mc.ServerQuery.maxPlayers(server) + "）：\n"
                + String.join("\n", players));
        return true;
    }

    /**
     * 排行榜：{@code #排行 [在线|发言|死亡]}，默认在线时长。
     *
     * <p>数据来自 {@link com.kele.serverlink.system.PlayerStats}（登录/登出/
     * 聊天/死亡事件实时累计）；只展示有记录的前 10 名。
     */
    private boolean handleRank(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (playerStats == null) {
            reply.accept(Lang.t("k.b7aebd26a9"));
            return true;
        }
        com.kele.serverlink.system.PlayerStats.Field field =
                com.kele.serverlink.system.PlayerStats.Field.ONLINE;
        String arg = args == null ? "" : args.trim();
        if (arg.startsWith(Lang.t("k.b4af54456f")) || arg.equalsIgnoreCase("msg")) {
            field = com.kele.serverlink.system.PlayerStats.Field.MESSAGES;
        } else if (arg.startsWith(Lang.t("k.328518dd75")) || arg.equalsIgnoreCase("death")) {
            field = com.kele.serverlink.system.PlayerStats.Field.DEATHS;
        } else if (arg.startsWith(Lang.t("k.20a42545b0")) || arg.equalsIgnoreCase("online")) {
            field = com.kele.serverlink.system.PlayerStats.Field.ONLINE;
        } else if (!arg.isEmpty()) {
            reply.accept(Lang.t("k.dd78afa505"));
            return true;
        }
        java.util.List<java.util.Map.Entry<String, com.kele.serverlink.system.PlayerStats.Entry>> top =
                playerStats.top(field, 10);
        if (top.isEmpty()) {
            reply.accept(Lang.t("k.d70331a0a4"));
            return true;
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.b634edf3aa")).append(field.label())
                .append(Lang.t("k.c286465f1c")).append(top.size()).append(Lang.t("k.ea16b0a29d"));
        int i = 1;
        for (java.util.Map.Entry<String, com.kele.serverlink.system.PlayerStats.Entry> e : top) {
            sb.append(i++).append(". ").append(e.getKey()).append("  ");
            switch (field) {
                case ONLINE -> sb.append(formatDuration(e.getValue().onlineSeconds));
                case MESSAGES -> sb.append(e.getValue().messages).append(Lang.t("k.ec192d17dd"));
                case DEATHS -> sb.append(e.getValue().deaths).append(Lang.t("k.5a3d4e998a"));
            }
            sb.append('\n');
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 秒 → 人类可读时长。 */
    private static String formatDuration(long seconds) {
        if (seconds < 60) {
            return seconds + Lang.t("k.5e07edd6a0");
        }
        long m = seconds / 60;
        if (m < 60) {
            return m + Lang.t("k.2afee6f9c9");
        }
        long h = m / 60;
        long rm = m % 60;
        if (h < 24) {
            return rm == 0 ? (h + Lang.t("k.0c47c63984")) : (h + Lang.t("k.063b6c48cf") + rm + Lang.t("k.2afee6f9c9"));
        }
        long d = h / 24;
        long rh = h % 24;
        return rh == 0 ? (d + Lang.t("k.ca8057c53d")) : (d + Lang.t("k.1a7fa6732d") + rh + Lang.t("k.0c47c63984"));
    }

    /**
     * 可运行时开关的系统：命令名 → 配置键。
     *
     * <p>原版每个系统都支持 {@code <系统名> 开启/关闭}。这里用一张表统一
     * 处理，避免每个 handler 各写一遍、也保证「改了配置立刻生效」——
     * 写盘后按开关所在系统做最小重载。
     */
    private static final java.util.Map<String, String> SWITCHABLE = java.util.Map.of(
            Lang.t("k.66997deae0"), "system.key_words.enable",
            Lang.t("k.7a042ae535"), "system.ban_words.enable",
            Lang.t("k.3e1ce1688f"), "system.todo.enable",
            Lang.t("k.18a0305c3d"), "system.vote.enable",
            Lang.t("k.5c49f6eec7"), "system.bound.enable",
            Lang.t("k.41e2559a8c"), "system.announce.enable",
            Lang.t("k.704a88f348"), "system.lag_alert.enable");

    /**
     * 处理「<系统名> 开启/关闭」。
     *
     * @return 回复文本；不是开关命令返回 {@code null}
     */
    private String handleSystemSwitch(String sub, String args, Context ctx) {
        String key = SWITCHABLE.get(sub);
        if (key == null) {
            return null;
        }
        String arg = args == null ? "" : args.trim();
        boolean wantOn = arg.equals("开启") || arg.equals("enable") || arg.equals("on");
        boolean wantOff = arg.equals("关闭") || arg.equals("disable") || arg.equals("off");
        if (!wantOn && !wantOff) {
            return null;
        }
        if (!ctx.isAdmin) {
            return Lang.t("k.b21e0912d2");
        }
        config.set(key, wantOn);
        // **不写盘**：MiniYaml.dump 不保留注释，写盘会把用户手写的分段式注释
        // 全部抹掉（自查发现的缺陷）。开关只改内存，重启后回到配置文件的值；
        // 要永久生效请手动改配置文件里的 enable。
        // 让依赖该开关的系统立刻重新加载
        if ("投票".equals(sub) && voteSystem != null) {
            voteSystem.reload();
        }
        return "「" + sub + Lang.t("k.145e77c98d") + (wantOn ? Lang.t("k.7b63d9858e") : Lang.t("k.4bef1f8b50"))
                + Lang.t("k.b9a6f3dcab");
    }

    /**
     * 未绑定检查：列出在线但未绑定的玩家。
     *
     * <p>原版查的是「群成员未绑定」（依赖群成员列表）；单 mod 无成员列表
     * 接口，改为查**在线玩家**——能覆盖「进服了但没绑定」这个真正影响
     * 白名单/通知的场景。
     */
    private boolean handleUnbound(Context ctx, java.util.function.Consumer<String> reply) {
        if (server == null) {
            reply.accept(Lang.t("k.e3337854d6"));
            return true;
        }
        java.util.List<String> online = com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
        if (online.isEmpty()) {
            reply.accept(Lang.t("k.d9f1aa0bf4"));
            return true;
        }
        java.util.List<String> unbound = new java.util.ArrayList<>();
        java.util.List<String> bound = new java.util.ArrayList<>();
        for (String name : online) {
            if (boundSystem.findByName(name) != null) {
                bound.add(name);
            } else {
                unbound.add(name);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("k.4a976b532e")).append(online.size()).append(Lang.t("k.bcba450450"))
                .append(bound.size()).append(Lang.t("k.d4af617cf7")).append(unbound.size());
        if (!unbound.isEmpty()) {
            sb.append(Lang.t("k.09e93f893b")).append(String.join("、", unbound));
            sb.append(Lang.t("k.87ca2826ab"));
        }
        reply.accept(sb.toString());
        return true;
    }

    /** TPS 查询。 */
    private boolean handleTps(Context ctx, java.util.function.Consumer<String> reply) {
        if (server == null) {
            reply.accept(Lang.t("k.e3337854d6"));
            return true;
        }
        com.kele.serverlink.mc.ServerQuery.TickStats stats =
                com.kele.serverlink.mc.ServerQuery.tickStats(server);
        if (stats.samples == 0) {
            reply.accept(Lang.t("k.163a700a18"));
            return true;
        }
        reply.accept(String.format(
                Lang.t("k.e1da9b3981"),
                stats.status(), stats.tps, 20.0, stats.averageMs, stats.targetMs, stats.samples));
        return true;
    }

    /** 远程执行 MC 命令。 */
    /**
     * {@code #mcdr <命令>} —— 把命令交给 MCDR 执行（需要配套 MCDR 插件）。
     *
     * <p>mod 跑在 MC 服务端进程里，MCDR 是另一个 Python 进程，两者没有 IPC。
     * 可行链路：mod 把命令**写进服务器控制台输出**（带标记），MCDR 插件监听
     * 输出（on_info）看到标记后用 {@code server.execute()} 把命令送回 MCDR
     * 的命令解析器 —— 于是 {@code !!MCDR reload} 这类 MCDR 命令就能生效。
     *
     * <p>标记常量见 {@code MCDR_MARKER}，插件侧按同一字符串匹配。
     */
    /**
     * {@code #拉取更新} —— 把最新版模组文件发到当前群。
     *
     * <p>自动匹配：文件名按 keleserverlink-&lt;当前MC版本&gt;-&lt;加载器&gt;-&lt;版本&gt;.jar
     * 拼出，因此不会把别的加载器/别的游戏版本的包发进来。
     *
     * <p>失败回退：任何模式不支持或上传失败，都会把**下载链接**发出来，
     * 保证用户一定拿得到。
     */
    private boolean handlePullUpdate(Context ctx, java.util.function.Consumer<String> reply) {
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.a3bd8f2928"));
            return true;
        }
        if (!ctx.isGroup) {
            reply.accept(Lang.t("k.4f525c7d1e"));
            return true;
        }
        if (gateway == null || !gateway.isConnected()) {
            reply.accept(Lang.t("k.1abd3f87b9"));
            return true;
        }
        com.kele.serverlink.system.UpdateChecker.Asset asset =
                new com.kele.serverlink.system.UpdateChecker().latestAsset(config);
        if (asset == null) {
            reply.accept(Lang.t("k.a4aabe52da"));
            return true;
        }
        reply.accept(Lang.t("k.da31938f1b") + asset.name() + " …");
        try {
            gateway.sendGroupFile(ctx.groupId, asset.url(), asset.name());
        } catch (UnsupportedOperationException e) {
            reply.accept(Lang.t("k.bdfc12a0cb") + asset.url());
        } catch (Exception e) {
            reply.accept(Lang.t("k.89a4694606") + e.getMessage()
                    + Lang.t("k.bd27684510") + asset.url());
        }
        return true;
    }

    private boolean handleMcdr(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.381e9b6fb3"));
            return true;
        }
        if (!config.getBoolean("mcdr.enable", true)) {
            reply.accept(Lang.t("k.5c02255873"));
            return true;
        }
        if (args == null || args.trim().isEmpty()) {
            reply.accept(Lang.t("mcdr.usage"));
            return true;
        }
        String cmd = args.trim();
        // **文件桥接**：不占用端口，通过 config/keleserverlink/mcdr_bridge.json
        // 与 MCDR 插件通信。插件用 execute_command（console 身份）执行，
        // 无人在线也能回档；结果写回文件，mod 轮询发群。
        // 先检测握手（plugin_ready）—— 没装插件就发下载链接，不假装执行。
        if (!bridgeReady()) {
            reply.accept(Lang.t("mcdr.bridge.offline"));
            return true;
        }
        // group 带平台前缀（qq:123 / telegram:456 / discord:789）：多平台
        // 接入同一 MCDR 时回传能区分来源，不会把 A 平台的消息发到 B 群
        writeMcdrBridgeRequest(cmd, ctx.bindPlatform().toLowerCase()
                + ":" + (ctx.groupId == null ? "" : ctx.groupId));
        // 同时开控制台捕获窗（QB 等插件用 say 输出，文件里拿不到）
        // 生命周期命令只接收 MCDR 直接回复，不把正常停服日志当作命令输出。
        consoleCaptureGroup = args.trim().matches("(?i)!!mcdr\\s+server\\s+(restart|stop)(?:\\s+.*)?") ? null : ctx.groupId;
        consoleCaptureBuf.setLength(0);
        consoleCaptureUntil = System.currentTimeMillis() + 8000L;
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;
    }

    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";

    /** MCDR 桥接文件（mod ↔ 桥接插件，无端口）。 */
    private volatile java.nio.file.Path mcdrBridgeFile;

    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */
    private final java.util.concurrent.atomic.AtomicReference<String> pendingInstall =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** 设置 MCDR 桥接文件路径（启动时调用）。 */
    public void setMcdrBridgeFile(java.nio.file.Path file) {
        this.mcdrBridgeFile = file;
    }

    /** 读桥接文件（不存在返回空对象）。 */
    private com.google.gson.JsonObject readBridge() {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return new com.google.gson.JsonObject();
        }
        try {
            String text = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            return com.google.gson.JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return new com.google.gson.JsonObject();
        }
    }

    /** 检测桥接插件是否连通（握手）。 */
    private boolean bridgeReady() {
        com.google.gson.JsonObject data = readBridge();
        return data.has("plugin_ready") && data.get("plugin_ready").isJsonPrimitive()
                && data.get("plugin_ready").getAsBoolean();
    }

    /**
     * 把 jar 内置的桥接插件解压到 MCDR 的 plugins 目录（服务器目录上一级）。
     *
     * <p>路径：{@code server.getServerDirectory().getParent()/plugins/kele_mod_updater.mcdr}
     * —— MCDR 的 working_directory 是 server/，所以上一级就是 MCDR 根目录。
     *
     * <p><b>二次确认</b>由命令层保证（用户回复 #mcdr install 才调到这里）。
     * 不覆盖已存在的文件（避免升级时丢用户配置），除非文件明显是旧版。
     */
    private String installBridgePlugin() {
        java.nio.file.Path serverDir = server == null ? null
                : com.kele.serverlink.core.McBridge.get().dataDir(server);
        if (serverDir == null) {
            return "[MCDR] 服务器实例未就绪，自动安装失败。请稍后再试。";
        }
        // **先转绝对路径**：getServerDirectory() 在开发环境下返回相对路径
        // （如 "run"），getParent() 会是 null → 误判为「无法确定服务器目录」。
        // 面板服通常是绝对路径，但转成绝对路径对两种情况都正确。
        serverDir = serverDir.toAbsolutePath().normalize();
        java.nio.file.Path parent = serverDir.getParent();
        if (parent == null) {
            return "[MCDR] 服务器目录没有上一级（" + serverDir
                    + "），自动安装失败。请手动把插件放进 MCDR 的 plugins/。";
        }
        java.nio.file.Path plugins = parent.resolve("plugins");
        // 目标文件名跟随内置插件自身的版本，避免写死版本号后装错名。
        java.nio.file.Path target = plugins.resolve("kele_mod_updater-v" + bridgePluginVersion() + ".mcdr");
        if (java.nio.file.Files.isDirectory(plugins)) {
            try (var installed = java.nio.file.Files.list(plugins)) {
                var matches = installed.filter(f -> f.getFileName().toString()
                        .matches("kele_mod_updater(?:-v[0-9.]+)?\\.?[0-9]*\\.mcdr")).toList();
                if (matches.size()>1) return "[MCDR] 检测到重复插件，请先在 plugins 中只保留一个版本。";
                if (!matches.isEmpty()) {
                    // 已有插件时**不覆盖**：正在被 MCDR 读取的 .mcdr 被替换会让
                    // Python zipimport 读到错位数据（zlib Error -5），连带拖垮
                    // MCDR 的 watchdog。改为提示用 !!klsl update 热更新。
                    return "[MCDR] 已安装 " + matches.get(0).getFileName()
                            + "，不再覆盖正在运行的插件文件。\n"
                            + "请发送 !!klsl update 让插件自行热更新，或手动删除旧文件后重新执行本命令。";
                }
            } catch (java.io.IOException e) { return "[MCDR] 请检查 plugins 目录权限。"; }
        }
        String res = "/keleserverlink/internal/kele_mod_updater.mcdr";
        try (java.io.InputStream in = com.kele.serverlink.command.CommandSystem.class
                .getResourceAsStream(res)) {
            if (in == null) {
                return "[MCDR] 内置插件资源缺失，自动安装失败。";
            }
            java.nio.file.Files.createDirectories(plugins);
            java.nio.file.Files.copy(in, target,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("[MCDR] 桥接插件已安装到 {}", target.toAbsolutePath());
            return Lang.t("mcdr.bridge.installed", target.toAbsolutePath());
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 自动安装插件失败：{}", e.toString());
            return "[MCDR] 自动安装失败（" + e.toString()
                    + "）。\n请手动下载 kele_mod_updater.mcdr 放进 MCDR 的 plugins/ 目录。";
        }
    }

    /**
     * 读取内置插件包的版本号（取自包内 mcdreforged.plugin.json）。
     *
     * <p>用于让安装的目标文件名跟随插件自身版本，避免写死版本号后装错名。
     */
    private String bridgePluginVersion() {
        try (java.io.InputStream in = com.kele.serverlink.command.CommandSystem.class
                .getResourceAsStream("/keleserverlink/internal/kele_mod_updater.mcdr")) {
            if (in == null) return "1.1";
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile("kele-plugin", ".mcdr");
            try {
                java.nio.file.Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(tmp.toFile())) {
                    java.util.zip.ZipEntry entry = zip.getEntry("mcdreforged.plugin.json");
                    if (entry == null) return "1.1";
                    String json = new String(zip.getInputStream(entry).readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                    return m.find() ? m.group(1) : "1.1";
                }
            } finally {
                java.nio.file.Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            return "1.1";
        }
    }

    /**
     * {@code #安装插件}：把 jar 内置的 MCDR 桥接插件装到 MCDR 的 plugins/。
     *
     * <p>二次确认：第一次发只给提示，回复 {@code #安装插件 y} 才真正覆盖安装。
     * 注意 {@code #mcdr install} 是纯转发（任何命令都转给 MCDR），
     * 不会走到这里 —— 用户反馈过这个歧义。
     */
    private boolean handleInstallPlugin(String args,
                                        Context ctx,
                                        java.util.function.Consumer<String> reply) {
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        String a = args == null ? "" : args.trim();
        boolean confirm = a.equalsIgnoreCase("y") || a.equalsIgnoreCase("yes")
                || a.equals("确认") || a.equals("是");
        String key = ctx.isGroup && ctx.groupId != null && !ctx.groupId.isEmpty()
                ? ctx.groupId : "console";
        if (confirm) {
            if (!key.equals(pendingInstall.get())) {
                reply.accept(Lang.t("mcdr.install.no_pending"));
                return true;
            }
            pendingInstall.set(null);
            reply.accept(installBridgePlugin());
            return true;
        }
        pendingInstall.set(key);
        reply.accept(Lang.t("mcdr.install.confirm"));
        return true;
    }

    /** 把命令 + 群号写进桥接文件。 */
    private void writeMcdrBridgeRequest(String cmd, String groupId) {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();
            com.google.gson.JsonObject req = new com.google.gson.JsonObject();
            req.addProperty("cmd", cmd);
            req.addProperty("group", groupId == null ? "" : groupId);
            req.addProperty("token", String.valueOf(System.currentTimeMillis())
                    + "-" + java.util.concurrent.ThreadLocalRandom.current().nextInt(100000));
            data.add("request", req);
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 写桥接文件失败：{}", e.toString());
        }
    }

    /**
     * 秒级调度：轮询桥接文件的 replies，发到对应群并清空。
     * 同时把 mod 侧状态写入文件（供插件/诊断查看）。
     */
    /** ConsoleTee 回调：捕获一行控制台输出。 */
    public void onConsoleLine(String line) {
        String g = consoleCaptureGroup;
        if (g == null) {
            return;
        }
        if (System.currentTimeMillis() > consoleCaptureUntil) {
            consoleCaptureGroup = null;
            flushConsoleCapture(g);
            return;
        }
        // 过滤：自己的伪造行、心跳、纯日志噪音
        if (line.contains("KeleServerLink") || line.contains("心跳")
                || line.contains("收到帧") || line.trim().isEmpty()) {
            return;
        }
        synchronized (consoleCaptureBuf) {
            if (consoleCaptureBuf.length() < 4000) {
                consoleCaptureBuf.append(line).append('\n');
            }
        }
    }

    /** 把捕获到的控制台输出发群。 */
    private void flushConsoleCapture(String groupId) {
        String text;
        synchronized (consoleCaptureBuf) {
            if (consoleCaptureBuf.length() == 0) {
                return;
            }
            text = consoleCaptureBuf.toString();
            consoleCaptureBuf.setLength(0);
        }
        // 去时间戳/颜色码/空行
        text = text.replaceAll("§.", "")
                .replaceAll("\\[\\d{2}:\\d{2}:\\d{2}\\] ", "")
                .replaceAll("\\[(?:Server thread|User Anticheat Thread)/[^\\]]+\\] ", "")
                .replaceAll("\\n{2,}", "\n").trim();
        if (text.isEmpty()) {
            return;
        }
        final String out = "[MCDR]\n" + text;
        final String gid = groupId;
        ASYNC_SEND.execute(() -> {
            if (gateway != null && gateway.isConnected()) {
                try {
                    gateway.sendGroupMessage(gid,
                            java.util.List.of(com.kele.serverlink.onebot.Segment.text(out)));
                } catch (Exception e) {
                    LOGGER.warn("[MCDR] 捕获回传失败：{}", e.toString());
                }
            }
        });
    }

    public void pollMcdrReplies() {
        String g = consoleCaptureGroup;
        if (g != null && System.currentTimeMillis() > consoleCaptureUntil) {
            consoleCaptureGroup = null;
            flushConsoleCapture(g);
        }
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();
            if (!data.has("replies") || !data.get("replies").isJsonArray()) {
                return;
            }
            com.google.gson.JsonArray arr = data.getAsJsonArray("replies");
            if (arr.size() == 0) {
                return;
            }
            // **按 group 聚合后整批发一条**：插件侧已把一次命令的多行输出
            // 合并成一条 reply（带 group），这里按群聚合直接发，保持顺序、不刷屏。
            // 不再搞「等攒齐」的 unsettled 等待 —— 那会让一条空 group 的回复
            // 阻塞整个队列（真机自查抓到）。
            java.util.List<com.google.gson.JsonElement> handled =
                    new java.util.ArrayList<>();
            java.util.LinkedHashMap<String, java.util.List<String>> byGroup =
                    new java.util.LinkedHashMap<>();
            for (var el : arr) {
                if (!el.isJsonObject()) {
                    handled.add(el);
                    continue;
                }
                com.google.gson.JsonObject item = el.getAsJsonObject();
                // 旧插件可能在停服后才写入回复。当前进程不重放上一次运行的输出。
                String requestId = item.has("token") && item.get("token").isJsonPrimitive() ? item.get("token").getAsString() : "";
                if (requestId.matches("[0-9]{13}.*") && Long.parseLong(requestId.substring(0,13)) < java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime()) {
                    handled.add(el);
                    continue;
                }
        // 回传 group 带平台前缀（写入时就是 qq:123 格式），剥前缀得到群号，
        // 前缀决定发到哪个平台
        String group = item.has("group") ? item.get("group").getAsString() : "";
        String replyPlatform = "QQ";
        if (group.contains(":")) {
            int ci = group.indexOf(':');
            String pf = group.substring(0, ci).toLowerCase();
            replyPlatform = switch (pf) {
                case "qq", "onebot" -> "QQ";
                case "telegram", "tg" -> "Telegram";
                case "discord", "dc" -> "Discord";
                default -> "QQ";
            };
            group = group.substring(ci + 1);
        }
                String text = item.has("text") ? item.get("text").getAsString() : "";
                // 空 group 无法投递：用当前捕获群兜底；仍为空则丢弃这一条，
                // 但不能因为它阻塞其它群的回复。
                if (group == null || group.isEmpty()) {
                    group = consoleCaptureGroup;
                }
                if (group == null || group.isEmpty()) {
                    handled.add(el);   // 丢弃，标记已处理，不阻塞其他
                    continue;
                }
                if (text.isEmpty()) {
                    handled.add(el);
                    continue;
                }
                text = text.replaceAll("§.", "");
                // 同一群号可能来自不同平台（前缀区分），key 带平台避免串台
                byGroup.computeIfAbsent(replyPlatform + "|" + group,
                        k -> new java.util.ArrayList<>()).add(text);
                handled.add(el);
            }
            if (!byGroup.isEmpty()) {
                for (var entry : byGroup.entrySet()) {
                    // key = "平台|群号"（写入时前缀决定平台）
                    int sep = entry.getKey().indexOf('|');
                    final String gid = sep >= 0
                            ? entry.getKey().substring(sep + 1) : entry.getKey();
                    final String joined = String.join("\n", entry.getValue());
                    // 整批一条消息、一次异步发送 → 顺序稳定、不刷屏
                    ASYNC_SEND.execute(() -> {
                        if (gateway != null && gateway.isConnected()) {
                            try {
                                gateway.sendGroupMessage(gid,
                                        java.util.List.of(com.kele.serverlink.onebot.Segment.text(
                                                "[MCDR]\n" + joined)));
                            } catch (Exception e) {
                                LOGGER.warn("[MCDR] 回传群 {} 失败：{}", gid, e.toString());
                            }
                        }
                    });
                }
            }
            if (!handled.isEmpty()) {
                java.util.Iterator<com.google.gson.JsonElement> it = arr.iterator();
                while (it.hasNext()) {
                    if (handled.contains(it.next())) {
                        it.remove();
                    }
                }
                java.nio.file.Files.writeString(f, data.toString(),
                        java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询桥接失败：{}", e.toString());
        }
    }

    private boolean handleExecute(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (commandExecutor == null) {
            reply.accept(Lang.t("k.5cb674980f"));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        if (args.isEmpty()) {
            reply.accept(Lang.t("k.235864fcdb"));
            return true;
        }
        String out = commandExecutor.executeAndCapture(args, 1000);
        if (out.isEmpty()) {
            reply.accept(Lang.t("k.9f08a58dd0"));
        } else {
            reply.accept(Lang.t("k.5754e54426") + out);
        }
        return true;
    }

    // ------------------------------------------------------------------ //
    // 子命令
    // ------------------------------------------------------------------ //

    /**
     * 绑定：{@code #绑定 <游戏ID> [基岩]}。
     *
     * <p>管理员可代绑：{@code #绑定 @QQ号 游戏ID}。
     */
    /**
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
            reply.accept(Lang.t("k.2d9b40dba7"));
            return true;
        }
        if (groupNames == null) {
            reply.accept(Lang.t("k.124e5595fa"));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.6138c34799"));
            return true;
        }
        String name = args == null ? "" : args.trim();
        if (name.isEmpty()) {
            String cur = groupNames.get(ctx.groupId);
            reply.accept(Lang.t("k.bec04f6891") + (cur == null ? Lang.t("k.cf6565e87a") : cur)
                    + Lang.t("k.7fe34f71b4"));
            return true;
        }
        if ("清除".equals(name) || "clear".equalsIgnoreCase(name) || "reset".equalsIgnoreCase(name)) {
            groupNames.set(ctx.groupId, null);
            reply.accept(Lang.t("k.ea0b7137cc"));
            return true;
        }
        if (name.length() > 32) {
            reply.accept(Lang.t("k.f56e472fbd"));
            return true;
        }
        groupNames.set(ctx.groupId, name);
        reply.accept(Lang.t("k.7d94a6661d") + name + Lang.t("k.e1548a2139") + name + "]");
        return true;
    }

    private boolean handleBind(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (!config.getBoolean("system.bound.enable", true)) {
            reply.accept(Lang.t("k.f85726b24e"));
            return true;
        }
        if (args.isEmpty()) {
            reply.accept(Lang.t("k.168d02b112") + Lang.t("k.005389d522")
                    + Lang.t("k.118987ffa5"));
            return true;
        }

        String targetUser = ctx.userId;
        String rest = args;

        // 代绑：@123456 或 123456 开头的目标
        if (rest.startsWith("@")) {
            rest = rest.substring(1).trim();
        }
        String[] parts = rest.split("\\s+");
        // 若第一个 token 是纯数字且当前用户是管理员 → 视为代绑目标
        if (parts.length >= 2 && parts[0].matches("\\d{5,}")
                && ctx.isAdmin) {
            targetUser = parts[0];
            parts = java.util.Arrays.copyOfRange(parts, 1, parts.length);
        }

        if (parts.length == 0) {
            reply.accept(Lang.t("k.2039882b04"));
            return true;
        }
        String playerName = parts[0];
        boolean isBedrock = parts.length > 1
                && (parts[1].equalsIgnoreCase(Lang.t("k.91abf18489")) || parts[1].equalsIgnoreCase("bedrock")
                || parts[1].equalsIgnoreCase("be"));

        // 玩家名格式校验：配置留空时用默认正则（旧行为留空不校验，
        // 可绑任意字符串并拼进白名单命令）；自定义正则写坏时回退默认，
        // 绝不 fail-open。注：无游戏内验证码机制，绑定仍无所有权证明，
        // 靠默认正则 + 原子占用检查 + 可选审核（system.community.approval）
        // 收紧；开启 whitelist_add_with_bound 前请评估抢绑风险。
        String pattern = config.getString("system.bound.player_name_pattern", "");
        String effectivePattern = pattern.isEmpty() ? "[A-Za-z0-9_]{3,16}" : pattern;
        boolean nameOk;
        try {
            nameOk = playerName.matches(effectivePattern);
        } catch (Exception e) {
            LOGGER.warn("[绑定] player_name_pattern 正则无效，回退默认正则: {}", e.toString());
            nameOk = playerName.matches("[A-Za-z0-9_]{3,16}");
        }
        if (!nameOk) {
            reply.accept(Lang.t("k.f9a16f024a"));
            return true;
        }

        // 占用检查 + 上限检查 + 绑定同一临界区（与 approvePlayer 共用
        // boundSystem 外层锁，BoundSystem.bindWithLimit 内部再原子校验），
        // 并发下不能多绑同一名或超上限；占用检查跨平台。
        int maxJava = config.getInt("system.bound.max_java_bound", 1);
        int maxBedrock = config.getInt("system.bound.max_bedrock_bound", 1);
        int limit = ctx.isAdmin ? -1 : (isBedrock ? maxBedrock : maxJava);
        BoundSystem.Player player;
        synchronized (boundSystem) {
            if (boundSystem.isNameBoundByOther(playerName, ctx.bindPlatform(), targetUser)) {
                reply.accept(Lang.t("k.bb757d94ba") + playerName + Lang.t("k.37f7518657"));
                return true;
            }
            if (limit > 0) {
                java.util.Set<String> mine = new java.util.LinkedHashSet<>();
                for (BoundSystem.Player pl
                        : boundSystem.findAllByAccount(ctx.bindPlatform(), targetUser)) {
                    mine.addAll(isBedrock ? pl.bedrockName : pl.javaName);
                }
                if (!mine.contains(playerName) && mine.size() >= limit) {
                    reply.accept(Lang.t("k.877ffb636e") + limit + Lang.t("k.f679464d28"));
                    return true;
                }
            }
            player = boundSystem.bindWithLimit(
                    ctx.bindPlatform(), targetUser, playerName, isBedrock, limit);
        }
        if (player == null) {
            reply.accept(Lang.t("k.a3cdc0e629"));
            return true;
        }

        // 绑定后自动加白
        boolean whitelistOk = addToWhitelist(playerName);
        if("Discord".equals(ctx.platform) && syncRole!=null) syncRole.accept(targetUser);

        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("k.2348e431d6")).append(playerName);
        if (!targetUser.equals(ctx.userId)) {
            sb.append(Lang.t("k.402e9879ea")).append(targetUser).append("）");
        }
        if (!whitelistOk && config.getBoolean("system.bound.whitelist_add_with_bound", false)) {
            sb.append(Lang.t("k.ea53b5786a"));
        }
        reply.accept(sb.toString());
        return true;
    }

    /**
     * 解绑：{@code #解绑 [游戏ID]}。
     *
     * <p>不带参数 = 解绑自己的全部绑定；管理员可代解绑：
     * {@code #解绑 @QQ号}（解绑该账号的全部绑定）。
     *
     * <p><b>白名单清理必须覆盖两条路径</b>：按游戏 ID 解绑与按账号解绑
     * （不带参数）都要移白 —— 旧实现只在 playerName 非空时移白，导致
     * 「#解绑」不带参数时白名单残留，已解绑的玩家还能进服。
     */
    private boolean handleUnbind(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (!config.getBoolean("system.bound.enable", true)) {
            reply.accept(Lang.t("k.f85726b24e"));
            return true;
        }
        String rest = args.trim();
        String targetAccount = ctx.userId;
        String playerName = null;
        boolean adminForceByName = false;

        // 管理员代解绑：#解绑 @QQ号 / #解绑 123456
        if (!rest.isEmpty()) {
            String token = rest.startsWith("@") ? rest.substring(1).trim() : rest;
            if (token.matches("\\d{5,}") && ctx.isAdmin) {
                targetAccount = token;
                rest = "";
            } else {
                playerName = rest.split("\\s+")[0];
            }
        }

        // 归属校验：普通用户只能解自己绑定的游戏 ID；解他人名字直接拒绝，
        // 更不能顺带把他人移出白名单。管理员按游戏名解绑 = 强制解绑。
        java.util.Set<String> ownedBefore =
                boundSystem.playerNamesOf(ctx.bindPlatform(), targetAccount);
        if (playerName != null
                && ownedBefore.stream().noneMatch(playerName::equalsIgnoreCase)) {
            if (ctx.isAdmin && boundSystem.findByName(playerName) != null) {
                adminForceByName = true;
            } else {
                reply.accept(Lang.t("k.01fe6205fa"));
                return true;
            }
        }
        if (playerName == null && ownedBefore.isEmpty()) {
            reply.accept(Lang.t("k.01fe6205fa"));
            return true;
        }

        // 先取快照再解绑（解绑后账号索引已清）；只有实际解绑成功才移白，
        // 且该游戏名已无任何绑定时才移（避免误伤仍绑定的同名玩家）。
        java.util.List<String> namesBefore = new java.util.ArrayList<>();
        if (playerName != null) {
            BoundSystem.Player p = boundSystem.findByName(playerName);
            namesBefore.add(p != null ? p.name : playerName);
        } else {
            namesBefore.addAll(ownedBefore);
        }
        boolean ok = adminForceByName
                ? boundSystem.unbind(ctx.bindPlatform(), null, playerName)
                : boundSystem.unbind(ctx.bindPlatform(), targetAccount, playerName);
        if (!ok) {
            reply.accept(Lang.t("k.01fe6205fa"));
            return true;
        }

        if ("Discord".equals(ctx.platform) && syncRole != null) {
            syncRole.accept(targetAccount);
        }
        if (config.getBoolean("system.bound.whitelist_remove_with_leave", true)) {
            for (String n : namesBefore) {
                if (boundSystem.findByName(n) == null) {
                    removeFromWhitelist(n);
                }
            }
        }

        if (!targetAccount.equals(ctx.userId) || adminForceByName) {
            reply.accept(Lang.t("k.8bc348b7d7")
                    + (adminForceByName ? playerName : targetAccount)
                    + Lang.t("k.06484000a9"));
        } else {
            reply.accept(Lang.t("k.f1142a51c5"));
        }
        return true;
    }

    /** 绑定列表（多绑全部列出）。 */
    private boolean handleList(Context ctx, java.util.function.Consumer<String> reply) {
        java.util.List<BoundSystem.Player> players =
                boundSystem.findAllByAccount(ctx.bindPlatform(), ctx.userId);
        if (players.isEmpty()) {
            reply.accept(Lang.t("k.fd4bc6595b"));
            return true;
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.9031d5a341"));
        for (BoundSystem.Player player : players) {
            for (String n : player.javaName) {
                sb.append("· ").append(n).append("（Java）\n");
            }
            for (String n : player.bedrockName) {
                sb.append("· ").append(n).append(Lang.t("k.346db5d647"));
            }
            if (player.javaName.isEmpty() && player.bedrockName.isEmpty()) {
                sb.append("· ").append(player.name).append('\n');
            }
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 我是谁。 */
    private boolean handleWhoAmI(Context ctx, java.util.function.Consumer<String> reply) {
        java.util.List<BoundSystem.Player> players =
                boundSystem.findAllByAccount(ctx.bindPlatform(), ctx.userId);
        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("k.59bd3b6ed5")).append(ctx.userId);
        if (ctx.isGroup) {
            sb.append(Lang.t("k.339eddcc05")).append(ctx.groupId);
        }
        if (!players.isEmpty()) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (BoundSystem.Player pl : players) {
                names.add(pl.displayName());
            }
            sb.append(Lang.t("k.11063068d8")).append(String.join("、", names));
        } else {
            sb.append(Lang.t("k.ed3ca67c09"));
        }
        reply.accept(sb.toString());
        return true;
    }

    /**
     * 连接方式的展示文案（配置视角，而不是网关视角）。
     *
     * <p>embedded 内部走的是官方 ws 栈，但用户配置里写的是 onebot ——
     * 直接显示 gateway.type() 会让人以为「我配的 onebot 怎么变成 ws 了」。
     */
    private String connectionLabel() {
        if (gateway == null) {
            return Lang.t("k.032227c8c6");
        }
        String type = config.getString("connector.QQ.connection.type", "onebot");
        if ("ws".equalsIgnoreCase(type)) {
            return Lang.t("k.ab9e77e504");
        }
        String sub = config.getString("connector.QQ.connection.onebot.mode", "external");
        if ("embedded".equalsIgnoreCase(sub) || "builtin".equalsIgnoreCase(sub)) {
            return Lang.t("k.dda50505e7");
        }
        return Lang.t("k.06f4235264");
    }

    /**
     * 改配置（v1.0.4）。
     *
     * <p>用法：{@code #改配置 <路径> <值>} 改一项并热重载；
     * {@code #改配置 <前缀>} 列出该前缀下可改的项。
     *
     * <p><b>权限</b>：管理员 + 群会话在 {@code config_chat_ids} 白名单里；
     * 白名单留空时只能私聊改（用户明确要求：没绑群就直接私聊机器人）。
     */
    public String handleEditConfigText(String args) {
        // 游戏内/RCON 调用：视为 QQ 平台、非群聊、管理员（绕过群白名单）
        StringBuilder out = new StringBuilder();
        Context cctx = new Context(false, "", "console", "Console", true);
        handleEditConfig(args, cctx, out::append);
        return out.toString();
    }

    private boolean handleEditConfig(String args, Context ctx,
                                     java.util.function.Consumer<String> reply) {
        if (configEditor == null) {
            reply.accept("配置编辑功能未初始化");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.334cb04163"));
            return true;
        }
        if (ctx.isGroup && !canEditConfigHere(ctx)) {
            reply.accept("本群未授权改配置。\n"
                    + "把本群 id 填到 connector." + ctx.platform
                    + ".permissions.config_chat_ids 后重载，或私聊机器人发命令。");
            return true;
        }
        String a = args == null ? "" : args.trim();
        // 禁改 permissions.*（改 admin_ids/admin_group_ids/friend_is_admin
        // = 持久提权）；列出/修改都拒绝，请到配置文件手动改。
        String probePath = a.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (probePath.contains(".permissions.") || probePath.endsWith(".permissions")
                || probePath.contains("admin_ids") || probePath.contains("admin_group_ids")
                || probePath.contains("friend_is_admin") || probePath.contains("group_admin")) {
            reply.accept("权限相关配置（permissions.*）不允许在聊天里修改，请直接编辑 config.yml。");
            return true;
        }
        if (a.isEmpty()) {
            StringBuilder sb = new StringBuilder("可修改的配置前缀：\n");
            for (String p : com.kele.serverlink.system.ConfigEditor.allowedPrefixes()) {
                sb.append("· ").append(p).append("*\n");
            }
            sb.append("\n用法：#改配置 <完整路径> <新值>");
            reply.accept(sb.toString());
            return true;
        }
        int sp = a.indexOf(' ');
        if (sp < 0) {
            String prefix = a;
            if (!com.kele.serverlink.system.ConfigEditor.isPathAllowed(prefix)) {
                reply.accept("该路径不允许修改。允许的前缀："
                        + String.join(" ", com.kele.serverlink.system.ConfigEditor.allowedPrefixes()));
                return true;
            }
            java.util.List<String> items = configEditor.listEditable(prefix);
            if (items.isEmpty()) {
                reply.accept("该前缀下没有可改的配置项。");
                return true;
            }
            StringBuilder sb = new StringBuilder("可修改项（" + items.size() + "）：\n");
            int n = 0;
            for (String it : items) {
                if (n++ >= 20) {
                    sb.append("… 共 ").append(items.size()).append(" 项");
                    break;
                }
                sb.append("· ").append(it).append("\n");
            }
            reply.accept(sb.toString().trim());
            return true;
        }
        String path = a.substring(0, sp).trim();
        String value = a.substring(sp + 1).trim();
        com.kele.serverlink.system.ConfigEditor.Result r = configEditor.apply(path, value);
        switch (r) {
            case OK:
                reply.accept("已修改并热重载：\n" + path + " = " + value);
                return true;
            case PATH_DENIED:
                reply.accept("该路径不允许修改。允许的前缀："
                        + String.join(" ", com.kele.serverlink.system.ConfigEditor.allowedPrefixes()));
                return true;
            case PATH_NOT_FOUND:
                reply.accept("配置项不存在：" + path + "\n"
                        + "（先用 #改配置 <前缀> 看可改的项）");
                return true;
            case VALUE_INVALID:
                reply.accept("值不合法或太长（上限 500 字符）。");
                return true;
            case SAVE_FAILED:
            default:
                reply.accept("写入 config.yml 失败，请看 keleserverlink.log。");
                return true;
        }
    }

    /** 当前会话是否被授权改配置（白名单留空 = 只能私聊）。 */
    private boolean canEditConfigHere(Context ctx) {
        String base = "connector." + ctx.platform + ".permissions.config_chat_ids";
        java.util.List<String> ids = config.getIdList(base);
        if (ids.isEmpty()) {
            return false;
        }
        return ids.contains(ctx.groupId);
    }

    /** 状态。 */
    private boolean handleStatus(Context ctx, java.util.function.Consumer<String> reply) {
        StringBuilder sb = new StringBuilder(Lang.t("k.d104f1fa01"));
        // 当前模组版本（取自 UpdateChecker 的常量，与日志头/更新检查同源）
        sb.append(Lang.t("status.version",
                com.kele.serverlink.system.UpdateChecker.CURRENT_VERSION));
        sb.append(Lang.t("k.47783d38a2")).append(connectionLabel());
        sb.append(Lang.t("k.21af560243"))
                .append(gateway != null && gateway.isConnected() ? Lang.t("k.899a74a00a") : Lang.t("k.d6c70f2f91"));
        if (gateway != null) {
            String selfId = gateway.getSelfId();
            if (!selfId.isEmpty()) {
                sb.append(Lang.t("k.369328444b")).append(selfId);
            }
        }
        sb.append(Lang.t("k.88cf949964")).append(boundSystem.size());
        // MCDR 桥接连通状态（便于确认 #检查更新/#mcdr 的引导依据）
        sb.append("\n").append(Lang.t("status.mcdr.bridge",
                bridgeReady() ? Lang.t("status.mcdr.online")
                        : Lang.t("status.mcdr.offline")));
        // TPS / 卡顿告警诊断：用户反馈「TPS 警告不生效」时靠这一段定位
        if (announcer != null) {
            try {
                sb.append("\n").append(announcer.lagStatus());
            } catch (Exception ignored) {
                // 诊断失败不影响状态输出
            }
        }
        if (sentOkSupplier != null) {
            long okCount = sentOkSupplier.getAsLong();
            long failCount = sentFailSupplier == null ? 0 : sentFailSupplier.getAsLong();
            sb.append(Lang.t("k.af0d030564")).append(okCount)
                    .append(Lang.t("k.6efa6f6d2e")).append(failCount);
            if (failCount > 0) {
                sb.append(Lang.t("k.6fd8a75603"));
            }
        }
        // 接收侧统计：QQ→MC 方向是否有消息在注入前就丢了
        com.kele.serverlink.mc.ChatInjector.Stats inj =
                com.kele.serverlink.mc.ChatInjector.getStats();
        if (inj.totalMessages > 0) {
            sb.append(Lang.t("k.63632d7f48")).append(inj.totalMessages)
                    .append(Lang.t("k.089dbc4d95")).append(inj.totalDelivered).append(Lang.t("k.ce7b402060"));
        }
        // MC 侧内存直读（免 RCON）—— 与 #玩家列表/#TPS 同源
        if (server != null) {
            sb.append(Lang.t("k.cb7462b0f0")).append(com.kele.serverlink.mc.ServerQuery.onlineCount(server))
                    .append('/').append(com.kele.serverlink.mc.ServerQuery.maxPlayers(server));
            com.kele.serverlink.mc.ServerQuery.TickStats stats =
                    com.kele.serverlink.mc.ServerQuery.tickStats(server);
            if (stats.samples > 0) {
                sb.append("\n· TPS：").append(String.format("%.2f", stats.tps))
                        .append('（').append(stats.status()).append('）');
            }
        }
        // 违禁词 / 关键词 / 待办 条目数
        if (banWordSystem != null) {
            sb.append(Lang.t("k.7fc43d9ccb")).append(banWordSystem.all().size()).append(Lang.t("k.cfdf7b4791"));
        }
        if (keyWordSystem != null) {
            sb.append(Lang.t("k.3d7b9ead3b")).append(keyWordSystem.all().size()).append(Lang.t("k.cfdf7b4791"));
        }
        if (todoSystem != null) {
            sb.append(Lang.t("k.416bd4b66e")).append(todoSystem.pendingCount())
                    .append(Lang.t("k.d75094e49a"));
        }
        reply.accept(sb.toString());
        return true;
    }

    // ------------------------------------------------------------------ //
    // 违禁词 / 关键词 / 待办
    // ------------------------------------------------------------------ //

    /**
     * 违禁词命令。
     *
     * <p>{@code #违禁词 添加 <词> [理由]} / {@code #违禁词 删除 <词>} /
     * {@code #违禁词 列表}
     */
    private boolean handleBanWord(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (banWordSystem == null) {
            reply.accept(Lang.t("k.87e16df0c6"));
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? Lang.t("k.f0f485438c") : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        // 写操作限管理员（任意群成员加违禁词可拦截全群、删光违禁词）
        if (!action.equals("列表") && !action.equals("list") && !ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.9fcf278a48"));
                    return true;
                }
                String[] w = rest.split("\\s+", 2);
                banWordSystem.add(w[0], w.length > 1 ? w[1] : "");
                reply.accept(Lang.t("k.1e95207172") + w[0] + "」");
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.6fd0587bb2"));
                    return true;
                }
                boolean ok = banWordSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? Lang.t("k.98ea992b49") + rest + "」" : Lang.t("k.f51c292cdf"));
                return true;
            }
            case "列表":
            case "list": {
                java.util.Map<String, String> all = banWordSystem.all();
                if (all.isEmpty()) {
                    reply.accept(Lang.t("k.7eb51b3af9"));
                    return true;
                }
                StringBuilder sb = new StringBuilder(Lang.t("k.6b5d182855"));
                for (java.util.Map.Entry<String, String> e : all.entrySet()) {
                    sb.append("· ").append(e.getKey());
                    if (e.getValue() != null && !e.getValue().isEmpty()) {
                        sb.append("（").append(e.getValue()).append("）");
                    }
                    sb.append('\n');
                }
                reply.accept(sb.toString().trim());
                return true;
            }
            default:
                reply.accept(Lang.t("k.3b521801d8"));
                return true;
        }
    }

    /**
     * 关键词命令。
     *
     * <p>{@code #关键词 添加 <词> <回复>} / {@code #关键词 删除 <词>} /
     * {@code #关键词 列表}
     */
    private boolean handleKeyWord(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (keyWordSystem == null) {
            reply.accept(Lang.t("k.de38009d56"));
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? Lang.t("k.f0f485438c") : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        // 写操作限管理员（任意群成员植入关键词自动回复 = 机器人替他说话）
        if (!action.equals("列表") && !action.equals("list") && !ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.b62e1223f6"));
                    return true;
                }
                String[] w = rest.split("\\s+", 2);
                if (w.length < 2) {
                    reply.accept(Lang.t("k.b62e1223f6"));
                    return true;
                }
                keyWordSystem.add(w[0], w[1]);
                reply.accept(Lang.t("k.ef4b480a73") + w[0] + "」");
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.2f0467685f"));
                    return true;
                }
                boolean ok = keyWordSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? Lang.t("k.9fb326616c") + rest + "」" : Lang.t("k.9e00efed3a"));
                return true;
            }
            case "列表":
            case "list": {
                java.util.Map<String, String> all = keyWordSystem.all();
                if (all.isEmpty()) {
                    reply.accept(Lang.t("k.db59822ed1"));
                    return true;
                }
                StringBuilder sb = new StringBuilder(Lang.t("k.9f7bdbf85a"));
                for (java.util.Map.Entry<String, String> e : all.entrySet()) {
                    sb.append("· ").append(e.getKey()).append('\n');
                }
                reply.accept(sb.toString().trim());
                return true;
            }
            default:
                reply.accept(Lang.t("k.5a7bc5742b"));
                return true;
        }
    }

    /**
     * 待办命令。
     *
     * <p>{@code #待办 添加 <内容>} / {@code #待办 完成 <id>} /
     * {@code #待办 删除 <id>} / {@code #待办 列表}
     */
    private boolean handleTodo(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (todoSystem == null) {
            reply.accept(Lang.t("k.b71f56c06a"));
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? Lang.t("k.f0f485438c") : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        // 写操作限管理员（添加/完成/删除他人的待办）
        if (!action.equals("列表") && !action.equals("list") && !ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.b3052235f3"));
                    return true;
                }
                String id = todoSystem.add(ctx.userId, rest);
                reply.accept(Lang.t("k.980e7389de") + id + "：" + rest);
                return true;
            }
            case "完成":
            case "done": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.15406f6981"));
                    return true;
                }
                boolean ok = todoSystem.setDone(rest.split("\\s+")[0], true);
                reply.accept(ok ? Lang.t("k.64aae64944") + rest + Lang.t("k.d064c961a1") : Lang.t("k.4b894dcf46"));
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept(Lang.t("k.c45cda06c9"));
                    return true;
                }
                boolean ok = todoSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? Lang.t("k.b6d2f04d08") + rest + "。" : Lang.t("k.4b894dcf46"));
                return true;
            }
            case "列表":
            case "list": {
                java.util.List<com.kele.serverlink.system.TodoSystem.Todo> list = todoSystem.list();
                if (list.isEmpty()) {
                    reply.accept(Lang.t("k.7a77b5fdac"));
                    return true;
                }
                StringBuilder sb = new StringBuilder(Lang.t("k.600f59a0fb"));
                for (java.util.Map.Entry<String, com.kele.serverlink.system.TodoSystem.Todo> e
                        : todoSystem.entrySet().entrySet()) {
                    com.kele.serverlink.system.TodoSystem.Todo t = e.getValue();
                    sb.append("#").append(e.getKey());
                    sb.append(t.done ? Lang.t("k.6ad8a6fb84") : Lang.t("k.7f1b661a6a"));
                    sb.append(t.text).append('\n');
                }
                reply.accept(sb.toString().trim());
                return true;
            }
            default:
                reply.accept(Lang.t("k.1fd3aca642"));
                return true;
        }
    }

    // ------------------------------------------------------------------ //
    // 权限与白名单
    // ------------------------------------------------------------------ //

    /**
     * 配置热重载（附带校验）。
     *
     * <p>重载后逐项检查关键配置，把问题直接告诉用户 —— 与旧插件的
     * {@code #配置检验} 行为对齐。校验不过不影响已运行的连接
     * （重载只改内存里的配置对象）。
     */
    private boolean handleReload(Context ctx, java.util.function.Consumer<String> reply) {
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.472ac86abf"));
            return true;
        }
        if (reloadRunnable == null) {
            reply.accept(Lang.t("k.e40ab69998"));
            return true;
        }
        try {
            reloadRunnable.run();
        } catch (Exception e) {
            reply.accept(Lang.t("k.fb4802481b") + e.getMessage());
            return true;
        }

        // 热校验：逐项列出问题
        java.util.List<String> problems = new java.util.ArrayList<>();
        String type = config.getString("connector.QQ.connection.type", "onebot");
        if ("ws".equals(type)) {
            if (config.getString("connector.QQ.connection.official.appid", "").isEmpty()) {
                problems.add(Lang.t("k.6e4edba662"));
            }
            if (config.getString("connector.QQ.connection.official.secret", "").isEmpty()) {
                problems.add(Lang.t("k.506630dc7c"));
            }
        } else {
            String host = config.getString("connector.QQ.connection.host", "");
            if (host.isEmpty()) {
                problems.add(Lang.t("k.059a4a925d"));
            }
        }
        java.util.List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");
        if (admins.isEmpty()) {
            problems.add(Lang.t("k.b52e278b03"));
        }
        int mml = config.getInt("connector.QQ.max_message_length", 2000);
        if (mml <= 0) {
            problems.add("max_message_length=" + mml + Lang.t("k.35c28db6ec"));
        }

        StringBuilder sb = new StringBuilder(Lang.t("k.9a9717e6e1"));
        if (problems.isEmpty()) {
            sb.append(Lang.t("k.c8fbddade4"));
        } else {
            sb.append(Lang.t("k.2fb9c2729a")).append(problems.size()).append(Lang.t("k.3d82c8249e"));
            for (String p : problems) {
                sb.append("· ").append(p).append('\n');
            }
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 重载回调（由主类注入 —— 重载要动连接器，命令层不直接依赖它）。 */
    private volatile Runnable reloadRunnable;

    /** 设置重载回调。 */
    public void setReloadRunnable(Runnable runnable) {
        this.reloadRunnable = runnable;
    }

    /**
     * 是否管理员：**只认 admin_ids 个人名单**。
     *
     * <p>旧语义「admin_group_ids 群里全员管理员」与「friend_is_admin
     * 任意私聊者管理员」是权限放大链（新成员/其他机器人/任意私聊者可
     * #执行 控制台、改配置、装插件），已收紧。管理群仍被监听
     * （shouldAcceptGroupMessage），但群成员身份本身不授予管理权限；
     * 要管理请把个人 id（ws 模式为虚拟号，#我是谁 可查）填进 admin_ids。
     *
     * @param platform 平台标识
     * @param userId  用户标识
     * @param groupId 命令来源群（私聊传 null；仅保留签名兼容，不参与判定）
     */
    public boolean isAdmin(String userId, String groupId) {
        return isAdmin(PLATFORM_QQ, userId, groupId);
    }

    /** 判定某平台的管理员（v1.0.4 多通道；只认个人名单）。 */
    public boolean isAdmin(String platform, String userId, String groupId) {
        if (userId == null || userId.isEmpty()) {
            return false;
        }
        String plat = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
        return config.getIdList("connector." + plat + ".permissions.admin_ids")
                .contains(userId);
    }

    /**
     * 加入白名单。
     *
     * <p>走**原版 {@code /whitelist} 命令**（见
     * {@link com.kele.serverlink.whitelist.WhitelistManager}）—— 不依赖
     * whitelist_api 插件，离线服务器也能用。
     *
     * @return 是否成功
     */
    private boolean addToWhitelist(String playerName) {
        if (!config.getBoolean("system.bound.whitelist_add_with_bound", false)) {
            return true;
        }
        if (whitelistManager == null) {
            return false;
        }
        try {
            return whitelistManager.addPlayer(playerName);
        } catch (Exception e) {
            LOGGER.warn("[白名单] 加入白名单失败: {}", e.toString());
            return false;
        }
    }

    /** 移出白名单。 */
    private boolean removeFromWhitelist(String playerName) {
        if (!config.getBoolean("system.bound.whitelist_remove_with_leave", true)) {
            return true;
        }
        if (whitelistManager == null) {
            return false;
        }
        try {
            return whitelistManager.removePlayer(playerName);
        } catch (Exception e) {
            LOGGER.warn("[白名单] 移出白名单失败: {}", e.toString());
            return false;
        }
    }

    // ------------------------------------------------------------------ //
    // 帮助
    // ------------------------------------------------------------------ //

    /** 帮助文本。 */
    /**
     * 切换语言命令（{@code #语言 en_us}）。
     *
     * <p>按群生效：同一个 bot 服务多个群时互不影响。
     */
    private boolean handleLanguage(String args, Context ctx,
                                  java.util.function.Consumer<String> reply) {
        String arg = args == null ? "" : args.trim();
        if (arg.isEmpty()) {
            reply.accept(com.kele.serverlink.util.Lang.t(
                    "cmd.lang.current", langOf(ctx.platform, ctx.groupId),
                    String.join(", ", com.kele.serverlink.util.Lang.available())));
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        String code = arg.toLowerCase().replace('-', '_');
        if (!com.kele.serverlink.util.Lang.available().contains(code)) {
            reply.accept(com.kele.serverlink.util.Lang.t(
                    "cmd.lang.unsupported", arg,
                    String.join(", ", com.kele.serverlink.util.Lang.available())));
            return true;
        }
        setGroupLanguage(langKey(ctx.platform, ctx.groupId), code);
        // **用新语言回复**：切换前 ThreadLocal 里还是旧语言，直接 t() 会
        // 用旧语言生成提示（真机踩过：切成英文却回「语言已切换为：en_us」）。
        com.kele.serverlink.util.Lang.setContextLanguage(code);
        try {
            reply.accept(com.kele.serverlink.util.Lang.t("cmd.lang.switched", code));
        } finally {
            com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.platform, ctx.groupId));
        }
        return true;
    }

    /**
     * 群内帮助文本（多语言）。
     *
     * <p>语言按群取（{@code #语言 en_us} 可切换），取不到就回退中文。
     */
    public String helpText() {
        return helpText(langOf(null));
    }

    /** 群内帮助文本（指定群）。 */
    public String helpTextFor(String groupId) {
        return helpText(langOf(groupId));
    }

    /** 群内帮助文本（指定语言）。 */
    public String helpText(String lang) {
        String p = getPrefix();
        com.kele.serverlink.util.Lang L = null;   // 占位，避免误用
        StringBuilder sb = new StringBuilder();
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.title")).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.section.bind")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.bind", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.unbind", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.bindlist", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.whoami", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.section.server")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.online", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.tps", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.section.group")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.todo", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.vote", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.rank", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.unbound", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.active", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.section.admin")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.bindgroup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.bindgroupid", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.unbindgroup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.banword", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.keyword", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.exec", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.section.other")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.status", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.configcheck", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.startup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.broadcast", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.language", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.update", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.lag", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.switch", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.reload", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.klsl", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.groupname", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.pull", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.mcdr", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.installplugin", p)).append('\n');
        // 命令清单入口：#命令列表 输出全部可执行命令（含用法）
        sb.append("· 查看全部可执行命令 → ").append(p).append("命令列表").append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.help", p));
        return sb.toString();
    }

    /**
     * 全部可执行命令清单（{@code #命令列表}）。
     *
     * <p>按「谁能用」分组，普通群员看不到管理员命令，避免误用。
     * 说明文字用 {@code 说明 + 用法} 的形式，用法里的 {@code <前缀>}
     * 会被替换成实际前缀。
     */
    private static final String[][] COMMAND_LIST = {
            {"绑定与身份",
                    "绑定 <游戏名>|把游戏 ID 和你的账号关联|用法：#绑定 Steve　绑定后可用 #查玩家 Steve 查你",
                    "解绑|解除绑定关系|用法：#解绑　解绑后不再能用玩家名查询你",
                    "绑定列表|查看已绑定的玩家|用法：#绑定列表　列出你已绑定的所有游戏名",
                    "我是谁|查看自己的绑定信息|用法：#我是谁　显示当前账号绑定的游戏名",
                    "未绑定|列出在线但未绑定的玩家|用法：#未绑定　帮助发现哪些在线玩家还没绑定",
                    "绑定群|把群与游戏名关联|用法：#绑群 Steve　绑定后该群内玩家可用群身份查服",
                    "解绑群|解除群绑定|用法：#解绑群 Steve"},
            {"查服与状态",
                    "在线|查看当前在线人数|用法：#在线　显示在线人数和玩家列表",
                    "在线玩家|查看在线玩家列表|用法：#在线玩家",
                    "玩家列表|查看在线玩家列表|用法：#玩家列表",
                    "TPS|查看服务器 TPS|用法：#TPS　显示当前 TPS 与每 tick 耗时",
                    "状态|查看模组自身的运行状态|用法：#状态 或 #status　显示连接方式、机器人标识、TPS、出站统计等（**这是模组状态，不是服务器状态**）",
                    "在线统计|查看在线人数曲线图|用法：#在线统计　可加时间范围：#在线统计 6h / 今天 / 昨天",
                    "人数统计|查看在线人数曲线图|用法：#人数统计",
                    "在线图|查看在线人数曲线图|用法：#在线图",
                    "性能统计|查看性能曲线图|用法：#性能统计　默认 24 小时",
                    "性能图|查看性能曲线图|用法：#性能图",
                    "状态图|查看 Minecraft 服务器状态|用法：#状态图 或 #服务器状态　显示在线人数、TPS、MSPT 和堆内存",
                    "周报|查看每周在线报告|用法：#周报",
                    "查玩家 <游戏名>|查询某个玩家的在线记录|用法：#查玩家 Steve　显示该玩家的在线曲线",
                    "档案|查看玩家档案|用法：#档案",
                    "全服状态|社区工单的汇总状态|用法：#全服状态"},
            {"群管理",
                    "待办|管理群待办事项|用法：#待办 列表 / #待办 添加 <内容> / #待办 完成 <id> / #待办 删除 <id>",
                    "投票|发起或查看群投票|用法：#投票",
                    "排行|查看群内排行|用法：#排行",
                    "排行榜|查看群内排行|用法：#排行榜",
                    "群名|查看或设置群名称|用法：#群名",
                    "设置群名|设置群名称|用法：#设置群名 <名称>　需管理员",
                    "违禁词|管理违禁词|用法：#违禁词 列表 / #违禁词 添加 <词> / #违禁词 删除 <词>",
                    "关键词|管理关键词|用法：#关键词 列表 / #关键词 添加 <词> / #关键词 删除 <词>",
                    "启动指令|查看开服时自动执行的指令|用法：#启动指令",
                    "活跃白名单|管理活跃白名单|用法：#活跃白名单　需管理员"},
            {"工单与反馈",
                    "工单 <编号>|查询一条工单|用法：#工单 3f2a1b9c4d5e　显示该工单的状态、正文、回复和结单说明",
                    "工单 列表|管理群查看工单收件箱|用法：#工单 列表 / #工单 待处理 2（翻页）/ #工单 已回复 / #工单 已结单 / #工单 全部　**仅管理群管理员可用**",
                    "反馈 <内容>|提交反馈|用法：#反馈 服务器延迟有点高　登记后可凭编号查询进度",
                    "举报 <内容>|提交举报|用法：#举报 有人开透视　登记后可凭编号查询进度",
                    "申请 <游戏名> 理由|申请白名单|用法：#申请 Steve 服务器建筑需要白名单　需开启审核后生效"},
            {"服主与更新",
                    "mcdr|把指令转发给 MCDR 执行|用法：#mcdr !!klsl check　可执行任意 MCDR 指令",
                    "拉取更新|从 GitHub 拉取最新模组|用法：#拉取更新　下载完成后重启服务器生效",
                    "下载更新|从 GitHub 拉取最新模组|用法：#下载更新",
                    "安装插件|安装 MCDR 桥接插件|用法：#安装插件　把 kele_mod_updater 装进 MCDR 的 plugins 目录",
                    "klsl|查看项目信息|用法：#klsl　显示仓库、Modrinth、当前版本和免责声明",
                    "配置检验|检查配置是否正确|用法：#配置检验　逐项检查配置、连接器和目录权限",
                    "重载配置|重新加载配置文件|用法：#重载配置　改完配置后执行",
                    "语言|切换群内语言|用法：#语言 en_us / #语言 zh_cn",
                    "告警|卡顿告警设置|用法：#告警 阈值 <TPS> <毫秒>　如 #告警 阈值 15 100"},
            {"管理员",
                    "执行 <指令>|在服务器控制台执行指令|用法：#执行 say hello　**需管理员**",
                    "广播 <内容>|向全服广播|用法：#广播 服务器 5 分钟后重启　**需管理员**",
                    "同步身份组|同步 Discord 身份组|用法：#同步身份组　需配置 Discord 身份组映射",
                    "工单回复 <编号> <内容>|回复工单|用法：#工单回复 3f2a1b9c4d5e 已处理　**仅管理群管理员**",
                    "工单结单 <编号> [说明]|给已回复的工单结单|用法：#工单结单 3f2a1b9c4d5e 已解决　**仅管理群管理员**",
                    "修改配置|在聊天里改配置|用法：#改配置 <键> <值>　**需管理员**",
                    "配置修改|在聊天里改配置|用法：#改设置 <键> <值>　**需管理员**"},
            {"帮助",
                    "帮助|查看使用帮助|用法：#帮助　显示新手菜单",
                    "帮助 全部|查看全部帮助条目|用法：#帮助 全部　显示语言文件里的完整帮助",
                    "帮助 统计|查看统计相关帮助|用法：#帮助 统计",
                    "帮助 管理|查看管理相关帮助|用法：#帮助 管理",
                    "命令列表|查看全部可执行命令|用法：#命令列表　列出所有命令；#命令列表 <命令名> 查看单条命令的详细用法",
                    "自检|一键自检|用法：#自检　检查版本、配置、连接器与目录权限",
                    "测试|一键自检|用法：#测试"},
    };

    /**
     * 剥掉命令的命名空间前缀。
     *
     * <p>{@code #kele 状态} / {@code #kele.状态} → {@code 状态}。
     * 不是命名空间形式就原样返回。
     *
     * <p>抽成纯函数是为了能脱离 Minecraft 环境单测。
     *
     * @param cmd 去掉前缀后的命令文本
     * @param ns  命名空间（空字符串表示不启用）
     * @return 剥掉命名空间后的命令
     */
    public static String stripNamespace(String cmd, String ns) {
        if (cmd == null) {
            return null;
        }
        if (ns == null || ns.isEmpty()) {
            return cmd;
        }
        for (String sep : new String[]{" ", "."}) {
            if (cmd.regionMatches(true, 0, ns + sep, 0, ns.length() + 1)) {
                return cmd.substring(ns.length() + 1).trim();
            }
        }
        return cmd;
    }

    /**
     * 命令清单的纯数据视图（供测试与自检使用）。
     *
     * <p>与 {@link #COMMAND_LIST} 同源，只是返回副本，避免外部改到内部状态。
     */
    public static String[][] commandListData() {
        return java.util.Arrays.stream(COMMAND_LIST).map(String[]::clone).toArray(String[][]::new);
    }

    private String usagePrefix() {
        String ns = config.getCommandNamespace();
        return getPrefix() + (ns != null && !ns.isBlank() && !config.isShortCommandAllowed() ? ns + " " : "");
    }

    private static boolean adminEntry(String name) {
        return switch (name) {
            case "工单 列表", "mcdr", "重载配置", "拉取更新", "下载更新", "配置检验", "安装插件",
                 "告警", "设置群名", "活跃白名单", "绑定群", "解绑群", "帮助 管理" -> true;
            default -> false;
        };
    }

    /**
     * {@code #命令列表}：输出全部可执行命令。
     *
     * <p>不带参数：列出所有命令（说明 + 用法）。普通群员只看到非管理员命令。
     * <p>带参数（{@code #命令列表 工单}）：只输出该命令的详细用法。
     */
    private boolean handleCommandList(Context ctx, String args,
                                      java.util.function.Consumer<String> reply) {
        String p = usagePrefix();
        String q = args == null ? "" : args.trim();
        if (!q.isEmpty()) {
            String one = commandDetail(q, ctx.isAdmin);
            if (one != null) {
                reply.accept(one);
                return true;
            }
            reply.accept("没有找到命令「" + q + "」。发送 " + p + "命令列表 查看全部命令。");
            return true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(ctx.isAdmin ? "全部命令（管理员）" : "可用命令")
                .append("（前缀 ").append(p).append("）\n");
        sb.append("发送 ").append(p).append("命令列表 <命令名> 可查看单条命令的详细用法。\n");
        for (String[] group : COMMAND_LIST) {
            boolean adminOnly = "管理员".equals(group[0]);
            if (adminOnly && !ctx.isAdmin) {
                continue;
            }
            sb.append('\n').append('【').append(group[0]).append('】').append('\n');
            for (int i = 1; i < group.length; i++) {
                String[] parts = group[i].split("\\|", 3);
                String name = parts[0];
                if (!ctx.isAdmin && adminEntry(name)) continue;
                String desc = parts.length > 1 ? parts[1] : "";
                String usage = parts.length > 2 ? parts[2] : "";
                sb.append("· ").append(name);
                if (!desc.isEmpty()) {
                    sb.append(" — ").append(desc);
                }
                if (!usage.isEmpty()) {
                    sb.append('\n').append("    ").append(usage.replace("#", p));
                }
                sb.append('\n');
            }
        }
        if (!ctx.isAdmin) {
            sb.append("\n管理员命令需在管理群由管理员使用。");
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /**
     * 查一条命令的详细用法。
     *
     * @param name 命令名（可带参数，如「工单 列表」）
     * @param admin 是否管理员（管理员命令只对管理员可见）
     * @return 找不到时返回 {@code null}
     */
    private String commandDetail(String name, boolean admin) {
        String p = usagePrefix();
        String query = name.replace('　', ' ').trim().replaceAll("\\s+", " ");
        String[] words = query.split(" ", 2);
        String head = switch (words[0]) {
            case "status" -> "状态";
            case "服务器状态" -> "状态图";
            case "卡不卡", "tps" -> "TPS";
            case "reload" -> "重载配置";
            case "MCDR" -> "mcdr";
            case "pull" -> "拉取更新";
            case "help" -> "帮助";
            case "commands", "cmds" -> "命令列表";
            case "online", "谁在线", "在线人数", "有谁在线" -> "在线";
            case "chart", "在线走势", "在线曲线", "人数曲线" -> "在线统计";
            default -> words[0];
        };
        query = head + (words.length == 2 ? " " + words[1] : "");
        if (query.matches("工单 (列表|待处理|已回复|已结单|全部)( .*)?")) query = "工单 列表";
        // 先匹配完整子命令，再考虑带占位符的通用条目；禁止权限失败后降级。
        for (int pass = 0; pass < 2; pass++) {
            for (String[] group : COMMAND_LIST) {
                for (int i = 1; i < group.length; i++) {
                    String[] parts = group[i].split("\\|", 3);
                    String cmdName = parts[0];
                    if (pass == 0 ? !cmdName.equals(query)
                            : !(cmdName.equals(head) || cmdName.startsWith(head + " <"))) continue;
                    if (!admin && ("管理员".equals(group[0]) || adminEntry(cmdName))) return null;
                    StringBuilder sb = new StringBuilder();
                    sb.append("【").append(group[0]).append("】\n");
                    sb.append("命令：").append(cmdName).append('\n');
                    if (parts.length > 1 && !parts[1].isEmpty()) {
                        sb.append("作用：").append(parts[1]).append('\n');
                    }
                    if (parts.length > 2 && !parts[2].isEmpty()) {
                        sb.append(parts[2].replace("#", p)).append('\n');
                    }
                    sb.append("\n发送 ").append(p).append("命令列表 查看全部命令。");
                    return sb.toString();
                }
            }
        }
        return null;
    }

    /**
     * 项目信息来源（仓库地址 / Modrinth / 版本）。
     *
     * <p>{@code #klsl} 命令（klele's serverlink 缩写）展示这些信息 + 免责声明。
     * 改仓库地址或发布新平台时只改这里。
     */
    private static final String REPO_URL = "github.com/szkele1145/kele-serverlink";
    private static final String MODRINTH_URL = "modrinth.com/mod/keleserverlink";
    private static final String ISSUES_URL = "github.com/szkele1145/kele-serverlink/issues";
    /** 当前版本（与 mods.toml / build.gradle 保持一致，发版时一起改）。 */
    public static final String VERSION = "1.1.0-beta4";

    /**
     * 一键自检（{@code #测试} / 游戏内 {@code /kele test}，v1.0.4）。
     *
     * <p>所有检查都是只读或「写临时文件后立即删除」，不产生副作用；
     * 用户怀疑模组装坏、配置写错时可以快速定位问题在哪一层。
     *
     * <p>检查项：模组版本与运行环境、配置文件、语言文件、各平台连接器、
     * 绑定数据、数据目录可写性、配置编辑器、MCDR 桥接文件。
     */
    public String selfTestText() {
        StringBuilder sb = new StringBuilder();
        sb.append("===== 自检报告 =====\n");
        java.util.List<String> fails = new java.util.ArrayList<>();
        java.util.List<String> warns = new java.util.ArrayList<>();

        // 1. 版本与环境
        try {
            String loader = com.kele.serverlink.core.McBridge.get().loader();
            String mc = com.kele.serverlink.core.McBridge.get().mcVersion();
            sb.append("[OK] 模组版本: ").append(VERSION)
                    .append("  加载器: ").append(loader)
                    .append("  MC: ").append(mc).append('\n');
        } catch (Exception e) {
            fails.add("版本信息读取失败: " + e.getClass().getSimpleName());
            sb.append("[FAIL] 版本信息读取失败\n");
        }

        // 2. 配置文件
        try {
            java.nio.file.Path cfg = config.getFile();
            if (cfg != null && java.nio.file.Files.isRegularFile(cfg)) {
                sb.append("[OK] 配置文件: ").append(cfg.getFileName())
                        .append("（").append(java.nio.file.Files.size(cfg)).append(" 字节）\n");
            } else {
                fails.add("config.yml 不存在");
                sb.append("[FAIL] 配置文件不存在\n");
            }
        } catch (Exception e) {
            fails.add("配置文件读取失败: " + e.getClass().getSimpleName());
            sb.append("[FAIL] 配置文件读取失败\n");
        }

        // 3. 语言文件
        try {
            String cur = Lang.current();
            String sample = Lang.t("k.87d4fe49d9"); // status 前缀，任取一个 key 验证
            boolean ok = sample != null && !sample.startsWith("k.");
            if (ok) {
                sb.append("[OK] 语言文件: 当前语言 ").append(cur).append('\n');
            } else {
                fails.add("语言 key 缺失（k.87d4fe49d9）");
                sb.append("[FAIL] 语言文件缺 key\n");
            }
        } catch (Exception e) {
            fails.add("语言系统异常: " + e.getClass().getSimpleName());
            sb.append("[FAIL] 语言系统异常\n");
        }

        // 4. 各平台连接器（QQ / Telegram / Discord 固定三项 —— 没启用的也
        //    标出来，避免用户以为漏检）
        //    已连接=OK；配置启用但没连上=WARN；配置没启用=SKIP（不算问题）
        for (String p : new String[]{"QQ", "Telegram", "Discord"}) {
            boolean enabled = config.getBoolean("connector." + p + ".enable", false);
            var gw = gatewayManager == null ? null : gatewayManager.get(p);
            boolean connected = "QQ".equals(p) ? gateway != null && gateway.isConnected() : gw != null && gw.isConnected();
            if (connected) {
                sb.append("[OK] ").append(p).append(": 已连接\n");
            } else if (!enabled) {
                sb.append("[SKIP] ").append(p).append(": 未启用\n");
            } else {
                warns.add(p + " 未连接，请核对机器人凭据、地址和代理后 /kele reload");
                sb.append("[WARN] ").append(p).append(": 已启用但未连接\n");
            }
        }

        // 5. 绑定数据
        try {
            int n = boundSystem == null ? 0 : boundSystem.size();
            sb.append("[OK] 绑定数据: ").append(n).append(" 条\n");
        } catch (Exception e) {
            fails.add("绑定数据读取失败: " + e.getClass().getSimpleName());
            sb.append("[FAIL] 绑定数据读取失败\n");
        }

        try {
            var dir=config.getFile().toAbsolutePath().getParent();
            var tmp=java.nio.file.Files.createTempFile(dir,".kele-check-",".tmp");
            try {
                java.nio.file.Files.writeString(tmp,"ServerLink");
                if (!"ServerLink".equals(java.nio.file.Files.readString(tmp))) throw new java.io.IOException();
            } finally { java.nio.file.Files.deleteIfExists(tmp); }
            sb.append("[OK] 数据目录读写和清理正常\n");
        } catch(Exception e) { fails.add("数据目录读写失败：检查空间和服务端用户权限"); }

        // 7. 配置编辑器
        if (configEditor != null) {
            sb.append("[OK] 配置编辑器就绪（#改配置 可用）\n");
        } else {
            warns.add("配置编辑器未初始化（#改配置 不可用）");
            sb.append("[WARN] 配置编辑器未初始化\n");
        }

        if (!config.getBoolean("mcdr.enable",true)) sb.append("[SKIP] MCDR 未启用\n");
        else try {
            var data=readBridge();
            if(data.has("plugin_ready") && data.get("plugin_ready").getAsBoolean())
                sb.append("[未验证] 已有 MCDR 握手记录，当前是否在线请用 ").append(getPrefix()).append("mcdr !!MCDR status 验证\n");
            else sb.append("[未验证] 未发现 MCDR 握手；不使用 MCDR 可忽略\n");
        } catch(Exception e) { warns.add("MCDR 桥接读取异常，请检查插件和桥接文件"); }
        if(!config.getBoolean("system.online_report.enable",true)) sb.append("[SKIP] 在线统计未启用\n");
        else {
            String key="system.online_report.";
            String timer=config.getString(key+"daily_time","");
            if(!timer.isBlank()) {
                if(!timer.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) warns.add("日报时间应为 HH:mm，例如 '21:00'");
                if(config.getStringList(key+"daily_groups").isEmpty()) warns.add("日报缺少目标群：填写 daily_groups");
            }
            if(!java.util.Set.of("light","dark").contains(config.getString(key+"theme","light"))) warns.add("主题只能填 light 或 dark");
            try {
                String check=com.kele.serverlink.system.ServerCards.diagnose();
                if(check==null) sb.append("[OK] Noto Sans SC 中文字形、PNG 编码及解码\n");
                else fails.add(check);
            } catch(LinkageError | RuntimeException e) { fails.add("绘图不可用，请检查 Java desktop 模块和字体环境"); }
            sb.append("[未验证] 真群收图：在目标群发送 ").append(getPrefix()).append("在线统计 6h\n");
        }

        // 汇总
        sb.append("====================\n");
        if (fails.isEmpty() && warns.isEmpty()) {
            sb.append("结论: 已执行的本地检查通过（不含外部联调）");
        } else {
            if (!fails.isEmpty()) {
                sb.append("结论: ").append(fails.size()).append(" 项失败 ✘\n");
                for (String f : fails) {
                    sb.append("  ✘ ").append(f).append('\n');
                }
            } else {
                sb.append("结论: 本地检查无失败，请处理以下提醒\n");
            }
            if (!warns.isEmpty()) {
                sb.append("警告 ").append(warns.size()).append(" 项:\n");
                for (String w : warns) {
                    sb.append("  ! ").append(w).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private boolean handleSelfTest(java.util.function.Consumer<String> reply) {
        reply.accept(selfTestText());
        return true;
    }

    /**
     * 项目信息 + 免责声明（{@code #klsl}）。
     *
     * <p>任何人可查（不限管理员）：用户需要知道这个 mod 从哪来、去哪反馈、
     * 以及使用风险 —— 尤其是「远程执行游戏命令」这类能力的责任边界。
     */
    private String projectInfoText() {
        return String.join("\n",
                "kele's ServerLink v" + VERSION,
                "",
                Lang.t("k.d0dcac694b") + REPO_URL,
                "· Modrinth：" + MODRINTH_URL,
                Lang.t("k.d13c354d2b") + ISSUES_URL,
                "",
                Lang.t("k.c5dba238df"),
                "",
                Lang.t("k.39f6675b08"),
                Lang.t("k.5592a66efd"),
                Lang.t("k.792cb8652e"),
                Lang.t("k.60187f123b"),
                Lang.t("k.2fff82b890"),
                Lang.t("k.06ef2954f3"),
                Lang.t("k.b9fac3df71"),
                Lang.t("k.2c5df84630"),
                Lang.t("k.4c4af23a18"),
                Lang.t("k.3e3b2a7a92"),
                Lang.t("k.5d45d26b50"),
                Lang.t("k.f0a5d7194e"),
                Lang.t("k.36b011b698"),
                "",
                Lang.t("k.63cb7d074b"));
    }
}
