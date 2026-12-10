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
    private volatile String consoleCaptureGroup;
    private volatile long consoleCaptureUntil;
    private final StringBuilder consoleCaptureBuf = new StringBuilder();

    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */
    public static final String PLATFORM_QQ = "QQ";

    /** 命令执行上下文。 */
    public static final class Context {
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

        public Context(boolean isGroup, String groupId, String userId, String displayName,
                       boolean isAdmin) {
            this.isGroup = isGroup;
            this.groupId = groupId;
            this.userId = userId;
            this.displayName = displayName == null ? "" : displayName;
            this.isAdmin = isAdmin;
        }
    }

    private final YamlConfig config;
    private final BoundSystem boundSystem;
    private final QQGateway gateway;
    /** 白名单管理（可为 null —— 服务器尚未就绪时）。 */
    private com.kele.serverlink.whitelist.WhitelistManager whitelistManager;
    /** 违禁词系统。 */
    private com.kele.serverlink.system.BanWordSystem banWordSystem;
    /** 关键词系统。 */
    private com.kele.serverlink.system.KeyWordSystem keyWordSystem;
    /** 定时广播 / 卡顿告警（Announcer）。 */
    private com.kele.serverlink.system.Announcer announcer;

    /** 添加定时广播的交互向导。 */
    private com.kele.serverlink.system.AnnounceWizard announceWizard;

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
    private com.kele.serverlink.system.GroupNames groupNames;
    /** 待办系统。 */
    private com.kele.serverlink.system.TodoSystem todoSystem;
    /** MC 命令执行（**不需要 RCON**）。 */
    private com.kele.serverlink.mc.CommandExecutor commandExecutor;
    /** ws 模式虚拟号映射（可为 null —— onebot 模式不需要）。 */
    private com.kele.serverlink.ws.IdMapper idMapper;
    /** 投票系统（可为 null —— 未初始化时命令给出提示）。 */
    private com.kele.serverlink.vote.VoteSystem voteSystem;
    /** 玩家统计（排行榜数据源）。 */
    private com.kele.serverlink.system.PlayerStats playerStats;
    /** 启动指令。 */
    private com.kele.serverlink.system.StartupCommands startupCommands;
    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;
    /** 活跃白名单。 */
    private com.kele.serverlink.system.ActiveWhiteList activeWhiteList;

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
    private net.minecraft.server.MinecraftServer server;

    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway) {
        this.config = config;
        this.boundSystem = boundSystem;
        this.gateway = gateway;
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
    private java.util.function.LongSupplier sentOkSupplier;
    private java.util.function.LongSupplier sentFailSupplier;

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
        com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.groupId));
        try {
            return executeInner(command, ctx, reply);
        } finally {
            com.kele.serverlink.util.Lang.clearContextLanguage();
        }
    }

    private boolean executeInner(String command, Context ctx,
                                 java.util.function.Consumer<String> reply) {
        if (command == null) {
            return false;
        }
        String cmd = command.trim();
        if (cmd.isEmpty()) {
            reply.accept(helpTextFor(ctx.groupId));
            return true;
        }

        // 拆第一个词作为子命令
        int space = cmd.indexOf(' ');
        String sub = space < 0 ? cmd : cmd.substring(0, space);
        String args = space < 0 ? "" : cmd.substring(space + 1).trim();

        // ---- 卡顿告警阈值（#告警 阈值 <tps> <mspt>）----
        if ("告警".equals(sub) || "lag".equals(sub)) {
            if (!ctx.isAdmin) {
                reply.accept(Lang.t("k.0a218a2ed6"));
                return true;
            }
            String a = args == null ? "" : args.trim();
            if (a.isEmpty() || a.equals("列表") || a.equals("查看")) {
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
                String num = arg.replaceAll("\\\\D+", "");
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

        switch (sub) {
            case "绑定":
            case "bind":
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
            case "设置群名":
            case "群名":
                return handleSetGroupName(args, ctx, reply);
            case "帮助":
            case "help":
                reply.accept(helpTextFor(ctx.groupId));
                return true;
            case "语言":
            case "language":
            case "lang":
                return handleLanguage(args, ctx, reply);
            case "状态":
            case "status":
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
                // mod 自带检查（按日期/MD5，见 UpdateChecker）
                String msg = new com.kele.serverlink.system.UpdateChecker()
                        .checkByDate(config).message();
                // 追加 MCDR 插件引导（插件有完整的检查更新逻辑）：
                // 桥接连通 → 群里一键执行；不连通 → 给 MCDR 手动步骤
                // 只在「发现更新」时追加引导；「已是最新」不打扰
                boolean isLatest = msg.startsWith(Lang.t("k.ed01ab702d"))
                        || msg.startsWith(Lang.t("k.d5880941dc"))
                        || msg.startsWith(Lang.t("k.715933b905"));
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
                reply.accept(voteSystem.handleCommand(args, ctx.isAdmin));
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
        // 未绑定：自动占一个空槽位
        java.util.List<String> slots = new java.util.ArrayList<>();
        slots.addAll(config.getIdList("connector.QQ.permissions.group_ids"));
        slots.addAll(config.getIdList("connector.QQ.permissions.admin_group_ids"));
        String bound = idMapper.autoBindSlot(openid, slots);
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
        String name = config.getString("mcdr.executor_name", "KeleBot");
        // **单 mod 实现**：MCDR 的 GeneralReactor 会对「来源是服务器 stdout 且能
        // 解析出 player」的每一行调用 execute_command —— 只要输出一行标准玩家
        // 聊天格式，MCDR 就把它当作该玩家发的 MCDR 命令执行。
        //
        // 格式必须精确：[HH:mm:ss] [Server thread/INFO]: <名字> 命令
        // （已验证：多一段 [KeleServerLink] 之类的日志前缀就解析失败）
        // 所以这里用 System.out 裸输出，不能用 LOGGER（会加模块前缀）。
        String time = java.time.LocalTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
        // **直写裸 stdout**：System.out 被 NeoForge 包进日志系统（会加
        // [STDOUT/]: [类:方法:行号] 前缀），MCDR 解析不出命令。
        // **必须带 <Name>**：MCDR 的 Info.get_command_source() 只有
        // is_from_console（控制台输入）或 is_player（带 <Name> 的玩家聊天）
        // 才返回 command source —— 不带 <Name> 的话 GeneralReactor 根本
        // 不会执行命令（实测源码确认）。
        // 解析验证：MCDR ForgeHandler 能正确解析本行 →
        //   player=KeleBot, content=!!cmd, is_player=True
        // **用真实在线玩家名**：MCDR 插件（如 QB）常检查「玩家是否真实
        // 在线 / 是否有权限」，伪造的机器人名 KeleBot 不在在线列表 →
        // 命令被忽略。用在线玩家名能让命令一定被 MCDR 接受。
        String execName = name;
        if (config.getBoolean("mcdr.use_online_player", true) && server != null) {
            java.util.List<String> online =
                    com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
            if (!online.isEmpty()) {
                execName = online.get(0);
                LOGGER.info("[MCDR] 用在线玩家 {} 的名义执行（绕过插件在线检查）", execName);
            }
        }
        // **完全照抄真实玩家聊天的日志格式**（真机对比确认）：
        //   真实：[Server] [20:20:27] [Server thread/INFO] [minecraft/MinecraftServer]: <kele_jiabin> !!MCDR
        //   之前：[Server] [19:58:17] [Server thread/INFO]: <KeleBot> !!MCDR reload all
        // 差异就是少了 [minecraft/MinecraftServer] 这一段 —— forge_handler
        // 实际运行认的是带这段的格式（真机：带这段的真实玩家命令有反应，
        // 不带的那段没反应）。用在线玩家名进一步保证权限/在线检查通过。
        // **文件桥接**：不占用端口，通过 config/keleserverlink/mcdr_bridge.json
        // 与 MCDR 插件通信。插件用 execute_command（console 身份）执行，
        // 无人在线也能回档；结果写回文件，mod 轮询发群。
        // 先检测握手（plugin_ready）—— 没装插件就发下载链接，不假装执行。
        if (!bridgeReady()) {
            reply.accept(Lang.t("mcdr.bridge.offline"));
            return true;
        }
        writeMcdrBridgeRequest(cmd, ctx.groupId);
        // 同时开控制台捕获窗（QB 等插件用 say 输出，文件里拿不到）
        consoleCaptureGroup = ctx.groupId;
        consoleCaptureBuf.setLength(0);
        consoleCaptureUntil = System.currentTimeMillis() + 8000L;
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;
    }

    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";

    /** MCDR 桥接文件（mod ↔ 桥接插件，无端口）。 */
    private java.nio.file.Path mcdrBridgeFile;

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
        java.nio.file.Path serverDir = server == null ? null : server.getServerDirectory();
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
        java.nio.file.Path target = plugins.resolve("kele_mod_updater.mcdr");
        // **总是覆盖安装**：不要求用户手动删旧文件。覆盖后提示重启 MCDR。
        // （Windows/Linux 上覆盖正在被 MCDR 读取的 .mcdr 一般没问题；
        //  即使失败也有下面的异常兜底提示。）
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
        java.util.concurrent.CompletableFuture.runAsync(() -> {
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
            // **等攒齐再发**：插件执行多行命令（!!qb list）时逐行写入，若每行
            // 立刻单独发 QQ，会乱序 + 刷屏。这里检测该 token 是否还在写入
            // （write_marker 时间戳）， unsettled 就等下一轮，攒齐后一次性发。
            long now = System.currentTimeMillis();
            java.util.List<com.google.gson.JsonElement> handled =
                    new java.util.ArrayList<>();
            // 按 group 聚合：一个群的一次命令输出合并成一条消息，保持写入顺序。
            java.util.LinkedHashMap<String, java.util.List<String>> byGroup =
                    new java.util.LinkedHashMap<>();
            boolean unsettled = false;
            for (var el : arr) {
                if (!el.isJsonObject()) {
                    handled.add(el);
                    continue;
                }
                com.google.gson.JsonObject item = el.getAsJsonObject();
                String group = item.has("group") ? item.get("group").getAsString() : "";
                String text = item.has("text") ? item.get("text").getAsString() : "";
                // 空 group（插件还没回填）→ 等下一轮，不标记处理
                if (group == null || group.isEmpty()) {
                    unsettled = true;
                    continue;
                }
                if (text.isEmpty()) {
                    handled.add(el);
                    continue;
                }
                text = text.replaceAll("§.", "");
                // 该命令刚写了行（1.5 秒内）→ 可能还有后续行，等下一轮攒齐
                long wt = item.has("wt") ? item.get("wt").getAsLong() : 0L;
                if (wt > 0 && now - wt < 1500L) {
                    unsettled = true;
                }
                byGroup.computeIfAbsent(group, k -> new java.util.ArrayList<>()).add(text);
                handled.add(el);
            }
            if (unsettled) {
                // 暂不发送，但也不移除任何行（等下一轮一起发）
                return;
            }
            if (!byGroup.isEmpty()) {
                for (var entry : byGroup.entrySet()) {
                    final String gid = entry.getKey();
                    final String joined = String.join("\n", entry.getValue());
                    // 整批一条消息、一次异步发送 → 顺序稳定、不刷屏
                    java.util.concurrent.CompletableFuture.runAsync(() -> {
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

        // 玩家名格式校验（可配置正则）
        String pattern = config.getString("system.bound.player_name_pattern", "");
        if (!pattern.isEmpty()) {
            try {
                if (!playerName.matches(pattern)) {
                    reply.accept(Lang.t("k.f9a16f024a"));
                    return true;
                }
            } catch (Exception e) {
                // 正则本身写坏了不该阻断绑定，只记日志
                LOGGER.warn("[绑定] player_name_pattern 正则无效: {}", e.toString());
            }
        }

        // 玩家名已被其他账号绑定 → 拒绝（旧插件 is_name_bound_by_other_user
        // 等价检查；同一账号重复绑同名是幂等操作，放行）
        if (boundSystem.isNameBoundByOther(playerName, PLATFORM_QQ, targetUser)) {
            reply.accept(Lang.t("k.bb757d94ba") + playerName + Lang.t("k.37f7518657"));
            return true;
        }

        // 绑定上限
        int maxJava = config.getInt("system.bound.max_java_bound", 1);
        int maxBedrock = config.getInt("system.bound.max_bedrock_bound", 1);
        if (!ctx.isAdmin) {
            BoundSystem.Player existing = boundSystem.findByAccount(PLATFORM_QQ, targetUser);
            int count = 0;
            if (existing != null) {
                count = isBedrock ? existing.bedrockName.size() : existing.javaName.size();
            }
            int limit = isBedrock ? maxBedrock : maxJava;
            if (limit > 0 && count >= limit) {
                reply.accept(Lang.t("k.877ffb636e") + limit + Lang.t("k.f679464d28"));
                return true;
            }
        }

        BoundSystem.Player player = boundSystem.bind(PLATFORM_QQ, targetUser, playerName, isBedrock);
        if (player == null) {
            reply.accept(Lang.t("k.a3cdc0e629"));
            return true;
        }

        // 绑定后自动加白
        boolean whitelistOk = addToWhitelist(playerName);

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

        // **先取快照再解绑**：unbind 会清掉账号索引，之后再 findByAccount
        // 必然返回 null，白名单就永远清不掉（审查发现）。查询顺序不能反。
        java.util.List<String> namesBefore = new java.util.ArrayList<>();
        BoundSystem.Player beforeAcc = boundSystem.findByAccount(PLATFORM_QQ, targetAccount);
        if (beforeAcc != null) {
            namesBefore.add(beforeAcc.name);
            namesBefore.addAll(beforeAcc.javaName);
            namesBefore.addAll(beforeAcc.bedrockName);
        }
        boolean ok = boundSystem.unbind(PLATFORM_QQ, targetAccount, playerName);
        if (!ok) {
            reply.accept(Lang.t("k.01fe6205fa"));
            return true;
        }

        // 移白：解绑的是哪个游戏 ID 就移哪个。按账号解绑时用解绑**前**
        // 收集的快照 namesBefore（unbind 清掉账号索引后再查必然 null，
        // 上一版快照收集了却没用上，白名单清不掉 —— 审查确认）。
        if (config.getBoolean("system.bound.whitelist_remove_with_leave", true)) {
            java.util.List<String> namesToRemove = new java.util.ArrayList<>();
            if (playerName != null) {
                namesToRemove.add(playerName);
            } else {
                namesToRemove.addAll(namesBefore);
            }
            for (String n : namesToRemove) {
                removeFromWhitelist(n);
            }
        }

        if (!targetAccount.equals(ctx.userId)) {
            reply.accept(Lang.t("k.8bc348b7d7") + targetAccount + Lang.t("k.06484000a9"));
        } else {
            reply.accept(Lang.t("k.f1142a51c5"));
        }
        return true;
    }

    /** 绑定列表。 */
    private boolean handleList(Context ctx, java.util.function.Consumer<String> reply) {
        BoundSystem.Player player = boundSystem.findByAccount(PLATFORM_QQ, ctx.userId);
        if (player == null) {
            reply.accept(Lang.t("k.fd4bc6595b"));
            return true;
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.9031d5a341"));
        for (String n : player.javaName) {
            sb.append("· ").append(n).append("（Java）\n");
        }
        for (String n : player.bedrockName) {
            sb.append("· ").append(n).append(Lang.t("k.346db5d647"));
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 我是谁。 */
    private boolean handleWhoAmI(Context ctx, java.util.function.Consumer<String> reply) {
        BoundSystem.Player player = boundSystem.findByAccount(PLATFORM_QQ, ctx.userId);
        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("k.59bd3b6ed5")).append(ctx.userId);
        if (ctx.isGroup) {
            sb.append(Lang.t("k.339eddcc05")).append(ctx.groupId);
        }
        if (player != null) {
            sb.append(Lang.t("k.11063068d8")).append(player.displayName());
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

    /** 状态。 */
    private boolean handleStatus(Context ctx, java.util.function.Consumer<String> reply) {
        StringBuilder sb = new StringBuilder(Lang.t("k.d104f1fa01"));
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
    private Runnable reloadRunnable;

    /** 设置重载回调。 */
    public void setReloadRunnable(Runnable runnable) {
        this.reloadRunnable = runnable;
    }

    /**
     * 是否管理员。
     *
     * <p>管理员判定（与旧插件语义一致）：
     * <ol>
     *   <li>{@code admin_ids} 列表命中 → 是；</li>
     *   <li>发起命令时所在的群在 {@code admin_group_ids} 里 → 管理群里
     *       所有人都是管理员。</li>
     * </ol>
     *
     * @param userId  用户标识
     * @param groupId 命令来源群（私聊传 null）
     */
    public boolean isAdmin(String userId, String groupId) {
        if (userId == null || userId.isEmpty()) {
            return false;
        }
        java.util.List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");
        if (admins.contains(userId)) {
            return true;
        }
        if (groupId != null && !groupId.isEmpty()) {
            java.util.List<String> adminGroups =
                    config.getIdList("connector.QQ.permissions.admin_group_ids");
            if (adminGroups.contains(groupId)) {
                return true;
            }
        }
        // friend_is_admin：私聊来源视为好友 = 管理员。
        // onebot 模式下私聊就是好友；官方 ws 模式私聊即 C2C 消息，
        // 同样按好友处理。群里仍走上面的白名单/管理群判定。
        if (groupId == null || groupId.isEmpty()) {
            if (config.getBoolean("connector.QQ.permissions.friend_is_admin", false)) {
                return true;
            }
        }
        return false;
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
                    "cmd.lang.current", langOf(ctx.groupId),
                    String.join(", ", com.kele.serverlink.util.Lang.available())));
            return true;
        }
        String code = arg.toLowerCase().replace('-', '_');
        if (!com.kele.serverlink.util.Lang.available().contains(code)) {
            reply.accept(com.kele.serverlink.util.Lang.t(
                    "cmd.lang.unsupported", arg,
                    String.join(", ", com.kele.serverlink.util.Lang.available())));
            return true;
        }
        setGroupLanguage(ctx.groupId, code);
        // **用新语言回复**：切换前 ThreadLocal 里还是旧语言，直接 t() 会
        // 用旧语言生成提示（真机踩过：切成英文却回「语言已切换为：en_us」）。
        com.kele.serverlink.util.Lang.setContextLanguage(code);
        try {
            reply.accept(com.kele.serverlink.util.Lang.t("cmd.lang.switched", code));
        } finally {
            com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.groupId));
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
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.lag", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.switch", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.reload", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.klsl", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.groupname", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.pull", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.mcdr", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.installplugin", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.tl(lang, "help.help", p));
        return sb.toString();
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
    public static final String VERSION = "1.0.3";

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