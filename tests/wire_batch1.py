# -*- coding: utf-8 -*-
"""批次 1：系统开关命令 + 启动指令 + 配置检验 + 未绑定检查 接进 CommandSystem。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
orig = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# ---------- 字段 ----------
rep("""    /** 玩家统计（排行榜数据源）。 */
    private com.kele.serverlink.system.PlayerStats playerStats;""",
    """    /** 玩家统计（排行榜数据源）。 */
    private com.kele.serverlink.system.PlayerStats playerStats;
    /** 启动指令。 */
    private com.kele.serverlink.system.StartupCommands startupCommands;
    /** 配置检验。 */
    private com.kele.serverlink.system.ConfigChecker configChecker;

    /** 注入启动指令。 */
    public void setStartupCommands(com.kele.serverlink.system.StartupCommands s) {
        this.startupCommands = s;
    }

    /** 注入配置检验。 */
    public void setConfigChecker(com.kele.serverlink.system.ConfigChecker c) {
        this.configChecker = c;
    }""", "fields")

# ---------- 系统开关：在 execute 分发前处理 ----------
rep("""        // ---- group_admin：群指令仅限管理员 ----""",
    """        // ---- 系统开关命令（原版每个系统都支持「<系统名> 开启/关闭」）----
        String switchReply = handleSystemSwitch(sub, args, ctx);
        if (switchReply != null) {
            reply.accept(switchReply);
            return true;
        }

        // ---- group_admin：群指令仅限管理员 ----""", "switch hook")

# ---------- 分发新增命令 ----------
rep("""            case "排行":
            case "排行榜":
            case "rank":
                return handleRank(args, ctx, reply);""",
    """            case "排行":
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
                reply.accept(configChecker.report());
                return true;
            case "未绑定":
            case "unbound":
                return handleUnbound(ctx, reply);""", "dispatch")

# ---------- 实现：开关 / 未绑定 ----------
HANDLE = '''    /**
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
        try {
            config.save();
        } catch (Exception e) {
            return "开关已生效但写盘失败（重启后会恢复）：" + e.getMessage();
        }
        // 让依赖该开关的系统立刻重新加载
        if ("投票".equals(sub) && voteSystem != null) {
            voteSystem.reload();
        }
        return "「" + sub + "」已" + (wantOn ? "开启" : "关闭") + "（已写入配置文件）。";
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
            sb.append("\\n未绑定：").append(String.join("、", unbound));
            sb.append("\\n提示他们发送 #绑定 <游戏ID>");
        }
        reply.accept(sb.toString());
        return true;
    }

    /** TPS 查询。 */'''

rep("""    /** TPS 查询。 */""", HANDLE, "handlers")

# ---------- 帮助 ----------
rep('''                p + "排行 在线|发言|死亡     玩家排行榜",''',
    '''                p + "排行 在线|发言|死亡     玩家排行榜",
                p + "未绑定                   在线未绑定玩家",''', "help unbound")

rep('''                p + "重载配置                 热重载配置文件",''',
    '''                p + "配置检验                 检查配置项是否可用",
                p + "启动指令 列表|执行       开服自动执行的命令",
                p + "关键词 开启|关闭         运行时开关（违禁词/待办/投票/绑定/广播/告警同）",
                p + "重载配置                 热重载配置文件",''', "help admin")

if t != orig:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("CommandSystem written")
else:
    print("NO CHANGE")
