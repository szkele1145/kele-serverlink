package com.kele.serverlink.command;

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

    /** 平台标识（绑定关系里用）。 */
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
     */
    private final java.util.Map<String, String> groupLanguages =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 取该群的语言（没有则用全局默认）。 */
    public String langOf(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        return groupLanguages.getOrDefault(groupId, com.kele.serverlink.util.Lang.current());
    }

    /** 设置该群的语言。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId != null && !groupId.isEmpty()) {
            groupLanguages.put(groupId, lang);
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

        // ---- 定时广播（#广播 列表 / #广播 立即 [序号]）----
        // 必须在 handleSystemSwitch 之前拦截，否则「列表/立即」会被当成
        // 非法的开启/关闭参数。
        if ("广播".equals(sub) || "定时消息".equals(sub)) {
            String arg = args == null ? "" : args.trim();
            if (arg.isEmpty() || arg.equals("列表") || arg.equals("list")
                    || arg.equals("查看")) {
                reply.accept(announcer == null ? "广播系统未初始化。"
                        : announcer.describe());
                return true;
            }
            if (arg.equals("添加") || arg.equals("新增") || arg.equals("add")) {
                if (!ctx.isAdmin) {
                    reply.accept("只有管理员能添加定时广播。");
                    return true;
                }
                if (announceWizard == null) {
                    reply.accept("向导未初始化。");
                    return true;
                }
                reply.accept(announceWizard.begin(ctx.groupId, ctx.userId));
                return true;
            }
            if (arg.startsWith("删除") || arg.startsWith("del")) {
                if (!ctx.isAdmin) {
                    reply.accept("只有管理员能删除定时广播。");
                    return true;
                }
                String num = arg.replaceAll("\\\\D+", "");
                if (num.isEmpty()) {
                    reply.accept("用法：#广播 删除 <序号>（序号见 #广播 列表）");
                    return true;
                }
                reply.accept(announcer == null ? "广播系统未初始化。"
                        : announcer.removeAt(Integer.parseInt(num)));
                return true;
            }
            if (arg.equals("取消") || arg.equals("cancel")) {
                reply.accept(announceWizard == null ? "向导未初始化。"
                        : announceWizard.cancel(ctx.groupId, ctx.userId));
                return true;
            }
            if (arg.startsWith("立即") || arg.startsWith("send")
                    || arg.startsWith("现在")) {
                if (!ctx.isAdmin) {
                    reply.accept("只有管理员能手动触发广播。");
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
                reply.accept(announcer == null ? "广播系统未初始化。"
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
            reply.accept("本群指令仅限管理员（Kele.group_admin 已开启）。");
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
                    reply.accept("启动指令未初始化。");
                    return true;
                }
                reply.accept(startupCommands.handleCommand(args, ctx.isAdmin));
                return true;
            case "配置检验":
            case "configcheck":
                if (configChecker == null) {
                    reply.accept("配置检验未初始化。");
                    return true;
                }
                // 会暴露连接配置的存在性（appid/secret 是否填写等），限管理员
                if (!ctx.isAdmin) {
                    reply.accept("仅管理员可执行配置检验。");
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
                reply.accept(new com.kele.serverlink.system.UpdateChecker()
                    .checkByDate(config).message());
                return true;
            case "投票":
            case "vote":
                if (voteSystem == null) {
                    reply.accept("投票系统未初始化。");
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
            reply.accept("当前连接模式不需要群绑定（真实群号天然对应）。");
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept("请在需要绑定的群里发送该命令。");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept("仅管理员可绑定群。");
            return true;
        }
        // 当前群标识可能是：配置槽位号 / 虚拟群号
        String openid = idMapper.toOpenid(ctx.groupId);
        if (openid == null || openid.isEmpty() || openid.equals(ctx.groupId)) {
            openid = idMapper.openidOfSlot(ctx.groupId);
        }
        if (openid == null || openid.isEmpty()) {
            reply.accept("当前群还没有建立 openid 映射。\n"
                    + "请先在这个群里 @机器人 发一条消息，再执行 #绑定群。");
            return true;
        }
        String slot = idMapper.slotOfOpenid(openid);
        if (slot != null) {
            reply.accept("当前群已绑定到配置群号：" + slot + "\n"
                    + "游戏内的 QQ 转发前缀会显示该群号的群名。");
            return true;
        }
        // 未绑定：自动占一个空槽位
        java.util.List<String> slots = new java.util.ArrayList<>();
        slots.addAll(config.getIdList("connector.QQ.permissions.group_ids"));
        slots.addAll(config.getIdList("connector.QQ.permissions.admin_group_ids"));
        String bound = idMapper.autoBindSlot(openid, slots);
        if (bound == null) {
            reply.accept("没有可用的空群号槽位。\n"
                    + "请在 connector.QQ.permissions.group_ids 里加一个群号，再执行 #绑定群。");
            return true;
        }
        reply.accept("绑定成功：当前群 → 配置群号 " + bound);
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
            reply.accept("当前连接模式不需要群绑定（真实群号天然对应）。");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept("仅管理员可绑定群。");
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept("请在需要绑定的群里发送该命令（绑定对象是当前群）。");
            return true;
        }
        if (args.isEmpty()) {
            java.util.Map<String, String> bindings = idMapper.slotBindings();
            StringBuilder sb = new StringBuilder("用法：#绑群 <配置里的群号>\n当前绑定：\n");
            if (bindings.isEmpty()) {
                sb.append("（无）");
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
            reply.accept("当前群还没有建立官方 openid 映射（群里发一条消息即可建立），"
                    + "稍后再试。");
            return true;
        }
        String bound = idMapper.bindSlotManually(openidForSlot, slot);
        if (bound == null) {
            reply.accept("绑定失败：槽位 " + slot + " 已被其它群占用（用 #解绑群 先解除，或换一个空槽位）。");
            return true;
        }
        reply.accept("绑定成功：当前群 ← 配置槽位 " + bound);
        return true;
    }

    /** 解除当前群的槽位绑定：{@code #解绑群}。 */
    private boolean handleUnbindGroup(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (idMapper == null) {
            reply.accept("当前连接模式不需要群绑定（真实群号天然对应）。");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept("仅管理员可解除群绑定。");
            return true;
        }
        if (!ctx.isGroup || ctx.groupId == null || ctx.groupId.isEmpty()) {
            reply.accept("请在需要解绑的群里发送该命令（解绑对象是当前群）。");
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
            reply.accept("当前群没有槽位绑定。");
            return true;
        }
        boolean ok = idMapper.unbindSlot(openidUnbind);
        reply.accept(ok ? "已解除当前群的槽位绑定。" : "当前群没有槽位绑定。");
        return true;
    }

    // ------------------------------------------------------------------ //
    // MC 侧查询（不需要 RCON）
    // ------------------------------------------------------------------ //

    /** 在线玩家列表。 */
    private boolean handlePlayerList(Context ctx, java.util.function.Consumer<String> reply) {
        if (server == null) {
            reply.accept("服务器未就绪。");
            return true;
        }
        java.util.List<String> players = com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
        if (players.isEmpty()) {
            reply.accept("当前没有在线玩家。");
            return true;
        }
        reply.accept("在线玩家（" + players.size() + "/" + com.kele.serverlink.mc.ServerQuery.maxPlayers(server) + "）：\n"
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
                .append("（前 ").append(top.size()).append(" 名）\n");
        int i = 1;
        for (java.util.Map.Entry<String, com.kele.serverlink.system.PlayerStats.Entry> e : top) {
            sb.append(i++).append(". ").append(e.getKey()).append("  ");
            switch (field) {
                case ONLINE -> sb.append(formatDuration(e.getValue().onlineSeconds));
                case MESSAGES -> sb.append(e.getValue().messages).append(" 条");
                case DEATHS -> sb.append(e.getValue().deaths).append(" 次");
            }
            sb.append('\n');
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

    /**
     * 可运行时开关的系统：命令名 → 配置键。
     *
     * <p>原版每个系统都支持 {@code <系统名> 开启/关闭}。这里用一张表统一
     * 处理，避免每个 handler 各写一遍、也保证「改了配置立刻生效」——
     * 写盘后按开关所在系统做最小重载。
     */
    private static final java.util.Map<String, String> SWITCHABLE = java.util.Map.of(
            "关键词", "system.key_words.enable",
            "违禁词", "system.ban_words.enable",
            "待办", "system.todo.enable",
            "投票", "system.vote.enable",
            "绑定", "system.bound.enable",
            "广播", "system.announce.enable",
            "告警", "system.lag_alert.enable");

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
            return "仅管理员可开关系统。";
        }
        config.set(key, wantOn);
        // **不写盘**：MiniYaml.dump 不保留注释，写盘会把用户手写的分段式注释
        // 全部抹掉（自查发现的缺陷）。开关只改内存，重启后回到配置文件的值；
        // 要永久生效请手动改配置文件里的 enable。
        // 让依赖该开关的系统立刻重新加载
        if ("投票".equals(sub) && voteSystem != null) {
            voteSystem.reload();
        }
        return "「" + sub + "」已" + (wantOn ? "开启" : "关闭")
                + "（仅本次运行生效；要永久生效请改配置里的 enable）";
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
            reply.accept("服务器未就绪。");
            return true;
        }
        java.util.List<String> online = com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
        if (online.isEmpty()) {
            reply.accept("当前没有在线玩家。");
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
        sb.append("在线 ").append(online.size()).append(" 人：已绑定 ")
                .append(bound.size()).append("，未绑定 ").append(unbound.size());
        if (!unbound.isEmpty()) {
            sb.append("\n未绑定：").append(String.join("、", unbound));
            sb.append("\n提示他们发送 #绑定 <游戏ID>");
        }
        reply.accept(sb.toString());
        return true;
    }

    /** TPS 查询。 */
    private boolean handleTps(Context ctx, java.util.function.Consumer<String> reply) {
        if (server == null) {
            reply.accept("服务器未就绪。");
            return true;
        }
        com.kele.serverlink.mc.ServerQuery.TickStats stats =
                com.kele.serverlink.mc.ServerQuery.tickStats(server);
        if (stats.samples == 0) {
            reply.accept("TPS 数据不足（服务器刚启动，请稍后再试）。");
            return true;
        }
        reply.accept(String.format(
                "服务器状态：%s%nTPS：%.2f / %.0f%n平均每 tick：%.2f ms（目标 %.0f ms）%n样本：%d",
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
            reply.accept("只有管理员能拉取模组文件。");
            return true;
        }
        if (!ctx.isGroup) {
            reply.accept("这个命令只能在群里用（要把文件发到群）。");
            return true;
        }
        if (gateway == null || !gateway.isConnected()) {
            reply.accept("QQ 未连接，无法发送。");
            return true;
        }
        com.kele.serverlink.system.UpdateChecker.Asset asset =
                new com.kele.serverlink.system.UpdateChecker().latestAsset(config);
        if (asset == null) {
            reply.accept("取不到最新版本（网络问题）。可先用 #检查更新 看详情。");
            return true;
        }
        reply.accept("正在拉取 " + asset.name() + " …");
        try {
            gateway.sendGroupFile(ctx.groupId, asset.url(), asset.name());
        } catch (UnsupportedOperationException e) {
            reply.accept("当前连接模式不支持发文件。下载链接：\\n" + asset.url());
        } catch (Exception e) {
            reply.accept("发文件失败：" + e.getMessage()
                    + "\\n下载链接：\\n" + asset.url());
        }
        return true;
    }

    private boolean handleMcdr(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (!ctx.isAdmin) {
            reply.accept("只有管理员能执行 MCDR 命令。");
            return true;
        }
        if (!config.getBoolean("mcdr.enable", true)) {
            reply.accept("MCDR 转发未启用（配置 mcdr.enable）。");
            return true;
        }
        if (args == null || args.trim().isEmpty()) {
            reply.accept("用法：#mcdr <命令>\\n"
                    + "示例：#mcdr !!MCDR reload\\n"
                    + "      #mcdr !!qb make 备份\\n"
                    + "要求：MCDR 的 permission.yml 里把 " 
                    + config.getString("mcdr.executor_name", "KeleBot") + " 设为 admin");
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
        System.out.println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);
        reply.accept("已转给 MCDR：" + cmd);
        return true;
    }

    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";

    private boolean handleExecute(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (commandExecutor == null) {
            reply.accept("命令执行器未初始化。");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept("仅管理员可执行服务器命令。");
            return true;
        }
        if (args.isEmpty()) {
            reply.accept("用法：#执行 <MC命令>");
            return true;
        }
        String out = commandExecutor.executeAndCapture(args, 1000);
        if (out.isEmpty()) {
            reply.accept("命令已执行（无输出）。");
        } else {
            reply.accept("命令输出：\n" + out);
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
            reply.accept("这个命令只能在群里用。");
            return true;
        }
        if (groupNames == null) {
            reply.accept("群名存储未初始化。");
            return true;
        }
        if (!ctx.isAdmin) {
            reply.accept("只有管理员能改群名。");
            return true;
        }
        String name = args == null ? "" : args.trim();
        if (name.isEmpty()) {
            String cur = groupNames.get(ctx.groupId);
            reply.accept("当前群名：" + (cur == null ? "(未设置，显示为 QQ)" : cur)
                    + "\n用法：#设置群名 <名字> ／ #设置群名 清除");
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

    private boolean handleBind(String args, Context ctx, java.util.function.Consumer<String> reply) {
        if (!config.getBoolean("system.bound.enable", true)) {
            reply.accept("绑定系统未启用。");
            return true;
        }
        if (args.isEmpty()) {
            reply.accept("用法：#" + "绑定 <游戏ID> [基岩]\n"
                    + "示例：#绑定 Steve");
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
            reply.accept("用法：#绑定 <游戏ID> [基岩]");
            return true;
        }
        String playerName = parts[0];
        boolean isBedrock = parts.length > 1
                && (parts[1].equalsIgnoreCase("基岩") || parts[1].equalsIgnoreCase("bedrock")
                || parts[1].equalsIgnoreCase("be"));

        // 玩家名格式校验（可配置正则）
        String pattern = config.getString("system.bound.player_name_pattern", "");
        if (!pattern.isEmpty()) {
            try {
                if (!playerName.matches(pattern)) {
                    reply.accept("游戏ID不符合要求的格式。");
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
            reply.accept("游戏ID「" + playerName + "」已被其他账号绑定。");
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
                reply.accept("绑定数量已达上限（" + limit + " 个）。");
                return true;
            }
        }

        BoundSystem.Player player = boundSystem.bind(PLATFORM_QQ, targetUser, playerName, isBedrock);
        if (player == null) {
            reply.accept("绑定失败。");
            return true;
        }

        // 绑定后自动加白
        boolean whitelistOk = addToWhitelist(playerName);

        StringBuilder sb = new StringBuilder();
        sb.append("绑定成功：").append(playerName);
        if (!targetUser.equals(ctx.userId)) {
            sb.append("（账号 ").append(targetUser).append("）");
        }
        if (!whitelistOk && config.getBoolean("system.bound.whitelist_add_with_bound", false)) {
            sb.append("\n注意：自动加入白名单失败（见服务器日志）。");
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
            reply.accept("绑定系统未启用。");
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
            reply.accept("未找到绑定关系。");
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
            reply.accept("已解绑账号 " + targetAccount + " 的全部绑定。");
        } else {
            reply.accept("解绑成功。");
        }
        return true;
    }

    /** 绑定列表。 */
    private boolean handleList(Context ctx, java.util.function.Consumer<String> reply) {
        BoundSystem.Player player = boundSystem.findByAccount(PLATFORM_QQ, ctx.userId);
        if (player == null) {
            reply.accept("你还没有绑定任何游戏ID。\n用法：#绑定 <游戏ID>");
            return true;
        }
        StringBuilder sb = new StringBuilder("你的绑定：\n");
        for (String n : player.javaName) {
            sb.append("· ").append(n).append("（Java）\n");
        }
        for (String n : player.bedrockName) {
            sb.append("· ").append(n).append("（基岩）\n");
        }
        reply.accept(sb.toString().trim());
        return true;
    }

    /** 我是谁。 */
    private boolean handleWhoAmI(Context ctx, java.util.function.Consumer<String> reply) {
        BoundSystem.Player player = boundSystem.findByAccount(PLATFORM_QQ, ctx.userId);
        StringBuilder sb = new StringBuilder();
        sb.append("你的 QQ 标识：").append(ctx.userId);
        if (ctx.isGroup) {
            sb.append("\n当前群：").append(ctx.groupId);
        }
        if (player != null) {
            sb.append("\n已绑定：").append(player.displayName());
        } else {
            sb.append("\n未绑定任何游戏ID");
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
            return "未启动";
        }
        String type = config.getString("connector.QQ.connection.type", "onebot");
        if ("ws".equalsIgnoreCase(type)) {
            return "ws 直连（官方语义）";
        }
        String sub = config.getString("connector.QQ.connection.onebot.mode", "external");
        if ("embedded".equalsIgnoreCase(sub) || "builtin".equalsIgnoreCase(sub)) {
            return "onebot（内置官方转接器）";
        }
        return "onebot（外部服务端）";
    }

    /** 状态。 */
    private boolean handleStatus(Context ctx, java.util.function.Consumer<String> reply) {
        StringBuilder sb = new StringBuilder("kele's ServerLink 状态\n");
        sb.append("· 连接方式：").append(connectionLabel());
        sb.append("\n· 连接状态：")
                .append(gateway != null && gateway.isConnected() ? "已连接 ✅" : "未连接 ❌");
        if (gateway != null) {
            String selfId = gateway.getSelfId();
            if (!selfId.isEmpty()) {
                sb.append("\n· 机器人标识：").append(selfId);
            }
        }
        sb.append("\n· 绑定玩家数：").append(boundSystem.size());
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
            sb.append("\n· 出站发送：成功 ").append(okCount)
                    .append(" / 失败 ").append(failCount);
            if (failCount > 0) {
                sb.append("（失败详情见日志 [发送] 行）");
            }
        }
        // 接收侧统计：QQ→MC 方向是否有消息在注入前就丢了
        com.kele.serverlink.mc.ChatInjector.Stats inj =
                com.kele.serverlink.mc.ChatInjector.getStats();
        if (inj.totalMessages > 0) {
            sb.append("\n· QQ→MC：收到 ").append(inj.totalMessages)
                    .append(" 条，累计投递 ").append(inj.totalDelivered).append(" 人次");
        }
        // MC 侧内存直读（免 RCON）—— 与 #玩家列表/#TPS 同源
        if (server != null) {
            sb.append("\n· 在线玩家：").append(com.kele.serverlink.mc.ServerQuery.onlineCount(server))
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
            sb.append("\n· 违禁词：").append(banWordSystem.all().size()).append(" 个");
        }
        if (keyWordSystem != null) {
            sb.append("\n· 关键词：").append(keyWordSystem.all().size()).append(" 个");
        }
        if (todoSystem != null) {
            sb.append("\n· 待办：").append(todoSystem.pendingCount())
                    .append(" 条未完成");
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
            reply.accept("违禁词系统未初始化。");
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? "列表" : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#违禁词 添加 <违禁词> [理由]");
                    return true;
                }
                String[] w = rest.split("\\s+", 2);
                banWordSystem.add(w[0], w.length > 1 ? w[1] : "");
                reply.accept("已添加违禁词「" + w[0] + "」");
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#违禁词 删除 <违禁词>");
                    return true;
                }
                boolean ok = banWordSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? "已删除违禁词「" + rest + "」" : "未找到该违禁词。");
                return true;
            }
            case "列表":
            case "list": {
                java.util.Map<String, String> all = banWordSystem.all();
                if (all.isEmpty()) {
                    reply.accept("暂无违禁词。");
                    return true;
                }
                StringBuilder sb = new StringBuilder("违禁词列表：\n");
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
                reply.accept("用法：#违禁词 添加|删除|列表 ...");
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
            reply.accept("关键词系统未初始化。");
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? "列表" : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#关键词 添加 <关键词> <回复内容>");
                    return true;
                }
                String[] w = rest.split("\\s+", 2);
                if (w.length < 2) {
                    reply.accept("用法：#关键词 添加 <关键词> <回复内容>");
                    return true;
                }
                keyWordSystem.add(w[0], w[1]);
                reply.accept("已添加关键词「" + w[0] + "」");
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#关键词 删除 <关键词>");
                    return true;
                }
                boolean ok = keyWordSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? "已删除关键词「" + rest + "」" : "未找到该关键词。");
                return true;
            }
            case "列表":
            case "list": {
                java.util.Map<String, String> all = keyWordSystem.all();
                if (all.isEmpty()) {
                    reply.accept("暂无关键词。");
                    return true;
                }
                StringBuilder sb = new StringBuilder("关键词列表：\n");
                for (java.util.Map.Entry<String, String> e : all.entrySet()) {
                    sb.append("· ").append(e.getKey()).append('\n');
                }
                reply.accept(sb.toString().trim());
                return true;
            }
            default:
                reply.accept("用法：#关键词 添加|删除|列表 ...");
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
            reply.accept("待办系统未初始化。");
            return true;
        }
        String[] parts = args.split("\\s+", 2);
        String action = parts.length == 0 ? "列表" : parts[0];
        String rest = parts.length > 1 ? parts[1].trim() : "";
        switch (action) {
            case "添加":
            case "add": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#待办 添加 <待办内容>");
                    return true;
                }
                String id = todoSystem.add(ctx.userId, rest);
                reply.accept("已添加待办 #" + id + "：" + rest);
                return true;
            }
            case "完成":
            case "done": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#待办 完成 <id>");
                    return true;
                }
                boolean ok = todoSystem.setDone(rest.split("\\s+")[0], true);
                reply.accept(ok ? "待办 #" + rest + " 已完成。" : "未找到该待办。");
                return true;
            }
            case "删除":
            case "remove": {
                if (rest.isEmpty()) {
                    reply.accept("用法：#待办 删除 <id>");
                    return true;
                }
                boolean ok = todoSystem.remove(rest.split("\\s+")[0]);
                reply.accept(ok ? "已删除待办 #" + rest + "。" : "未找到该待办。");
                return true;
            }
            case "列表":
            case "list": {
                java.util.List<com.kele.serverlink.system.TodoSystem.Todo> list = todoSystem.list();
                if (list.isEmpty()) {
                    reply.accept("暂无待办。");
                    return true;
                }
                StringBuilder sb = new StringBuilder("待办列表：\n");
                for (java.util.Map.Entry<String, com.kele.serverlink.system.TodoSystem.Todo> e
                        : todoSystem.entrySet().entrySet()) {
                    com.kele.serverlink.system.TodoSystem.Todo t = e.getValue();
                    sb.append("#").append(e.getKey());
                    sb.append(t.done ? " [已完成] " : " [进行中] ");
                    sb.append(t.text).append('\n');
                }
                reply.accept(sb.toString().trim());
                return true;
            }
            default:
                reply.accept("用法：#待办 添加|完成|删除|列表 ...");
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
            reply.accept("仅管理员可重载配置。");
            return true;
        }
        if (reloadRunnable == null) {
            reply.accept("重载功能未初始化。");
            return true;
        }
        try {
            reloadRunnable.run();
        } catch (Exception e) {
            reply.accept("重载失败：" + e.getMessage());
            return true;
        }

        // 热校验：逐项列出问题
        java.util.List<String> problems = new java.util.ArrayList<>();
        String type = config.getString("connector.QQ.connection.type", "onebot");
        if ("ws".equals(type)) {
            if (config.getString("connector.QQ.connection.official.appid", "").isEmpty()) {
                problems.add("ws 模式缺少 connector.QQ.connection.official.appid");
            }
            if (config.getString("connector.QQ.connection.official.secret", "").isEmpty()) {
                problems.add("ws 模式缺少 connector.QQ.connection.official.secret");
            }
        } else {
            String host = config.getString("connector.QQ.connection.host", "");
            if (host.isEmpty()) {
                problems.add("onebot 模式缺少 connector.QQ.connection.host");
            }
        }
        java.util.List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");
        if (admins.isEmpty()) {
            problems.add("未配置管理员（connector.QQ.permissions.admin_ids），管理命令不可用");
        }
        int mml = config.getInt("connector.QQ.max_message_length", 2000);
        if (mml <= 0) {
            problems.add("max_message_length=" + mml + " ≤ 0，会导致分片死循环（已回退默认 2000）");
        }

        StringBuilder sb = new StringBuilder("配置已重载。\n");
        if (problems.isEmpty()) {
            sb.append("校验通过 ✅");
        } else {
            sb.append("发现 ").append(problems.size()).append(" 个问题：\n");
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
        reply.accept(com.kele.serverlink.util.Lang.t("cmd.lang.switched", code));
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
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.title")).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.bind")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bind", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbind", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindlist", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.whoami", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.server")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.online", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.tps", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.group")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.todo", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.vote", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.rank", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbound", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.active", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.admin")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindgroup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindgroupid", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbindgroup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.banword", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.keyword", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.exec", p)).append('\n');
        sb.append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.other")).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.status", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.configcheck", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.startup", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.broadcast", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.language", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.switch", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.reload", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.klsl", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.groupname", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.pull", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.mcdr", p)).append('\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.help", p));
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
    public static final String VERSION = "1.0.2";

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
                "· 仓库：" + REPO_URL,
                "· Modrinth：" + MODRINTH_URL,
                "· 问题反馈：" + ISSUES_URL,
                "",
                "· 许可证：CC BY-NC-ND 4.0（源码公开，禁止二创与商用）",
                "",
                "「免责声明」",
                "本模组源码公开，按「现状」提供，不附带任何担保。",
                "· 允许原样分享（整合包、服务器包）",
                "· 禁止二次创作 / 修改后再发布",
                "· 禁止商业使用",
                "使用本模组即表示你理解并自行承担以下风险：",
                "· QQ 与游戏聊天互通意味着 QQ 侧内容会出现在服务器内，",
                "  请自行管理群成员与权限；",
                "· 本模组可远程执行游戏命令（有高危命令黑名单，但无法穷举），",
                "  误用/滥用造成的后果由使用者承担；",
                "· 绑定关系、白名单变更会写入服务器配置目录，请自行备份；",
                "· 第三方接入端（OneBot 服务端 / QQ 官方平台）的可用性与",
                "  数据政策不受本模组控制。",
                "",
                "与 Minecraft、Mojang、腾讯 QQ 均无隶属关系。");
    }
}
