# -*- coding: utf-8 -*-
"""把 common26/ 的多通道改造（v1.0.4）同步到 common/。

common/ 对应 MC 1.20.1 / 1.21.1，与 common26/ 结构几乎一致，
但 MC API 部分不同 —— 本脚本只做**平台无关**的替换，不碰 MC API 调用。
"""
import re
import sys

BASE = r'F:\vibe coding工程\gugubot-qq-ws'
COMMON = BASE + r'\common\src\main\java\com\kele\serverlink'

changed = []


def patch(path, rules):
    with open(path, encoding='utf-8') as f:
        src = f.read()
    orig = src
    for old, new in rules:
        if old not in src:
            print(f'  WARN not found in {path}: {old[:70]!r}')
            continue
        src = src.replace(old, new)
    if src != orig:
        with open(path, 'w', encoding='utf-8', newline='\n') as f:
            f.write(src)
        changed.append(path)
        print(f'  patched {path}')


# ---------------- CommandSystem ----------------
cmd = COMMON + r'\command\CommandSystem.java'
print('== CommandSystem ==')
patch(cmd, [
    # 1) Context 加 platform 字段
    ("""    public static final class Context {
        /** 是否群聊。 */
        public final boolean isGroup;""",
     """    public static final class Context {
        /** 平台标识（QQ / Telegram / Discord）—— 绑定系统按平台分组。 */
        public final String platform;
        /** 是否群聊。 */
        public final boolean isGroup;"""),

    ("""        public Context(boolean isGroup, String groupId, String userId, String displayName,
                       boolean isAdmin) {
            this.isGroup = isGroup;""",
     """        public Context(String platform, boolean isGroup, String groupId, String userId,
                       String displayName, boolean isAdmin) {
            this.platform = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
            this.isGroup = isGroup;"""),

    ("""            this.displayName = displayName == null ? "" : displayName;
            this.isAdmin = isAdmin;
        }
    }""",
     """            this.displayName = displayName == null ? "" : displayName;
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
    }"""),

    # 2) 绑定系统用平台
    ("boundSystem.isNameBoundByOther(playerName, PLATFORM_QQ, targetUser)",
     "boundSystem.isNameBoundByOther(playerName, ctx.bindPlatform(), targetUser)"),
    ("BoundSystem.Player existing = boundSystem.findByAccount(PLATFORM_QQ, targetUser);",
     "BoundSystem.Player existing = boundSystem.findByAccount(ctx.bindPlatform(), targetUser);"),
    ("BoundSystem.Player player = boundSystem.bind(PLATFORM_QQ, targetUser, playerName, isBedrock);",
     "BoundSystem.Player player = boundSystem.bind(ctx.bindPlatform(), targetUser, playerName, isBedrock);"),
    ("BoundSystem.Player beforeAcc = boundSystem.findByAccount(PLATFORM_QQ, targetAccount);",
     "BoundSystem.Player beforeAcc = boundSystem.findByAccount(ctx.bindPlatform(), targetAccount);"),
    ("boolean ok = boundSystem.unbind(PLATFORM_QQ, targetAccount, playerName);",
     "boolean ok = boundSystem.unbind(ctx.bindPlatform(), targetAccount, playerName);"),
    ("BoundSystem.Player player = boundSystem.findByAccount(PLATFORM_QQ, ctx.userId);",
     "BoundSystem.Player player = boundSystem.findByAccount(ctx.bindPlatform(), ctx.userId);"),

    # 3) 语言分组带平台前缀
    ("""    /** 取该群的语言（没有则用全局默认）。 */
    public String langOf(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        return groupLanguages.getOrDefault(groupId, com.kele.serverlink.util.Lang.current());
    }""",
     """    /** 取该群的语言（没有则用全局默认）。 */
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
    }"""),

    ("com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.groupId));",
     "com.kele.serverlink.util.Lang.setContextLanguage(langOf(ctx.platform, ctx.groupId));"),
    ('"cmd.lang.current", langOf(ctx.groupId),', '"cmd.lang.current", langOf(ctx.platform, ctx.groupId),'),
    ("setGroupLanguage(ctx.groupId, code);",
     "setGroupLanguage(langKey(ctx.platform, ctx.groupId), code);"),

    # 4) isAdmin 按平台
    ("""    public boolean isAdmin(String userId, String groupId) {
        if (userId == null || userId.isEmpty()) {
            return false;
        }
        java.util.List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");""",
     """    public boolean isAdmin(String userId, String groupId) {
        return isAdmin(PLATFORM_QQ, userId, groupId);
    }

    /** 判定某平台的管理员（v1.0.4 多通道）。 */
    public boolean isAdmin(String platform, String userId, String groupId) {
        if (userId == null || userId.isEmpty()) {
            return false;
        }
        String plat = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
        java.util.List<String> admins = config.getIdList(
                "connector." + plat + ".permissions.admin_ids");"""),

    ("""            java.util.List<String> adminGroups =
                    config.getIdList("connector.QQ.permissions.admin_group_ids");""",
     """            java.util.List<String> adminGroups = config.getIdList(
                    "connector." + plat + ".permissions.admin_group_ids");"""),

    ("""            if (config.getBoolean("connector.QQ.permissions.friend_is_admin", false)) {""",
     """            if (config.getBoolean(
                    "connector." + plat + ".permissions.friend_is_admin", false)) {"""),

    # 5) manager 字段 + 构造
    ("    private final QQGateway gateway;",
     """    private final QQGateway gateway;
    /** 多通道网关管理器（v1.0.4）。 */
    private final com.kele.serverlink.gateway.ChatGatewayManager gatewayManager;"""),

    ("""    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway) {
        this.config = config;
        this.boundSystem = boundSystem;
        this.gateway = gateway;
    }""",
     """    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway) {
        this(config, boundSystem, gateway, null);
    }

    /** 多通道构造（v1.0.4）。 */
    public CommandSystem(YamlConfig config, BoundSystem boundSystem, QQGateway gateway,
                         com.kele.serverlink.gateway.ChatGatewayManager gatewayManager) {
        this.config = config;
        this.boundSystem = boundSystem;
        this.gateway = gateway;
        this.gatewayManager = gatewayManager;
    }"""),

    # 6) ConfigEditor 字段 + setter
    ("""    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;""",
     """    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;
    /** 配置编辑（v1.0.4：群里/私聊直接改 config.yml）。 */
    private com.kele.serverlink.system.ConfigEditor configEditor;

    /** 注入配置编辑。 */
    public void setConfigEditor(com.kele.serverlink.system.ConfigEditor editor) {
        this.configEditor = editor;
    }"""),

    # 7) #改配置 命令
    ("""            case "配置检验":
            case "configcheck":""",
     """            case "改配置":
            case "改设置":
            case "setconfig":
            case "config":
                return handleEditConfig(args, ctx, reply);
            case "配置检验":
            case "configcheck":"""),
])

# 7b) handleEditConfig 方法（插在 handleStatus 前）
with open(cmd, encoding='utf-8') as f:
    src = f.read()
if 'handleEditConfig' not in src:
    method = '''    /**
     * 改配置（v1.0.4）。
     *
     * <p>用法：{@code #改配置 <路径> <值>} 改一项并热重载；
     * {@code #改配置 <前缀>} 列出该前缀下可改的项。
     *
     * <p><b>权限</b>：管理员 + 群会话在 {@code config_chat_ids} 白名单里；
     * 白名单留空时只能私聊改（用户明确要求：没绑群就直接私聊机器人）。
     */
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
            reply.accept("本群未授权改配置。\\n"
                    + "把本群 id 填到 connector." + ctx.platform
                    + ".permissions.config_chat_ids 后重载，或私聊机器人发命令。");
            return true;
        }
        String a = args == null ? "" : args.trim();
        if (a.isEmpty()) {
            StringBuilder sb = new StringBuilder("可修改的配置前缀：\\n");
            for (String p : com.kele.serverlink.system.ConfigEditor.allowedPrefixes()) {
                sb.append("· ").append(p).append("*\\n");
            }
            sb.append("\\n用法：#改配置 <完整路径> <新值>");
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
            StringBuilder sb = new StringBuilder("可修改项（" + items.size() + "）：\\n");
            int n = 0;
            for (String it : items) {
                if (n++ >= 20) {
                    sb.append("… 共 ").append(items.size()).append(" 项");
                    break;
                }
                sb.append("· ").append(it).append("\\n");
            }
            reply.accept(sb.toString().trim());
            return true;
        }
        String path = a.substring(0, sp).trim();
        String value = a.substring(sp + 1).trim();
        com.kele.serverlink.system.ConfigEditor.Result r = configEditor.apply(path, value);
        switch (r) {
            case OK:
                reply.accept("已修改并热重载：\\n" + path + " = " + value);
                return true;
            case PATH_DENIED:
                reply.accept("该路径不允许修改。允许的前缀："
                        + String.join(" ", com.kele.serverlink.system.ConfigEditor.allowedPrefixes()));
                return true;
            case PATH_NOT_FOUND:
                reply.accept("配置项不存在：" + path + "\\n"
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
'''
    marker = '    /** 状态。 */\n'
    if marker in src:
        src = src.replace(marker, method, 1)
        with open(cmd, 'w', encoding='utf-8', newline='\n') as f:
            f.write(src)
        changed.append(cmd)
        print('  patched handleEditConfig insert')
    else:
        print('  WARN: 状态 marker not found')
        sys.exit(1)

print('done, changed:', len(changed))
