# -*- coding: utf-8 -*-
"""CommandSystem：接多语言 + #语言 命令。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段：按群保存语言
rep("""    /** 注入 Announcer（供 #广播 列表 / 立即 使用）。 */""",
    """    /**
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

    /** 注入 Announcer（供 #广播 列表 / 立即 使用）。 */""", "group language field")

# 2) 命令分发：加 #语言
rep("""            case "帮助":
            case "help":
                reply.accept(helpText());
                return true;""",
    """            case "帮助":
            case "help":
                reply.accept(helpText());
                return true;
            case "语言":
            case "language":
            case "lang":
                return handleLanguage(args, ctx, reply);""", "language command")

# 3) handleLanguage 方法
rep("""    public String helpText() {""",
    """    /**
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

    public String helpText() {""", "handleLanguage method")

# 4) helpText 改成多语言
old_help = '''    public String helpText() {
        String p = getPrefix();
        return String.join("\\n",
                "kele's ServerLink —— QQ ⇄ Minecraft 双向互通",
                "",
                "「绑定与身份」",
                p + "绑定 <游戏ID> [基岩]    绑定自己的游戏账号",
                p + "解绑 [游戏ID]            解绑账号",
                p + "绑定列表                 查看自己的绑定",
                p + "我是谁                   查看自己的标识与绑定",
                "",
                "「服务器查询」（无需 RCON）",
                p + "在线 / 玩家列表          查看在线玩家",
                p + "TPS                      查看服务器性能",
                "",
                "「群内协作」",
                p + "待办 添加|完成|删除|列表 群内协作待办",
                p + "投票 列表|类型|删除     群投票（发关键词发起与表决）",
                p + "排行 在线|发言|死亡     玩家排行榜",
                p + "未绑定                   在线未绑定玩家",
                p + "活跃白名单 添加|删除|列表  标记活跃玩家",
                "",
                "「群管理」（管理员）",
                p + "绑定群                   官方模式：自动绑定当前群（无需填群号）",
                p + "绑群 <群号>            官方模式：把当前群绑到指定槽位",
                p + "解绑群                 官方模式：解除当前群的槽位绑定",
                p + "违禁词 添加|删除|列表    管理违禁词",
                p + "关键词 添加|删除|列表    管理自动回复",
                p + "执行 <MC命令>            远程执行服务器命令",
                "",
                "「其他」",
                p + "状态                     连接与运行状态",
                p + "配置检验                 检查配置项是否可用",
                p + "启动指令 列表|执行       开服自动执行的命令",
                p + "广播 列表|立即 [序号]    查看定时消息 / 立即发一条",
                p + "关键词 开启|关闭         运行时开关（违禁词/待办/投票/绑定/广播/告警同）",
                p + "重载配置                 热重载配置文件",
                p + "klsl                     项目信息 / 仓库 / 免责声明",
                p + "设置群名 <名字>          设置本群在游戏内的显示名",
                p + "拉取更新                 下载最新模组文件发到本群",
                p + "mcdr <命令>              转给 MCDR 执行（如 !!MCDR reload）",
                p + "帮助                     显示本帮助");
    }'''

new_help = '''    /**
     * 群内帮助文本（多语言）。
     *
     * <p>语言按群取（{@code #语言 en_us} 可切换），取不到就回退中文。
     */
    public String helpText() {
        return helpText(langOf(currentGroupId));
    }

    /** 群内帮助文本（指定语言）。 */
    public String helpText(String lang) {
        String p = getPrefix();
        com.kele.serverlink.util.Lang L = null;   // 占位，避免误用
        StringBuilder sb = new StringBuilder();
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.title")).append('\\n');
        sb.append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.bind")).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bind", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbind", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindlist", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.whoami", p)).append('\\n');
        sb.append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.server")).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.online", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.tps", p)).append('\\n');
        sb.append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.group")).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.todo", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.vote", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.rank", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbound", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.active", p)).append('\\n');
        sb.append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.admin")).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindgroup", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.bindgroupid", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.unbindgroup", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.banword", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.keyword", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.exec", p)).append('\\n');
        sb.append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.section.other")).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.status", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.configcheck", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.startup", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.broadcast", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.language", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.switch", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.reload", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.klsl", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.groupname", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.pull", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.mcdr", p)).append('\\n');
        sb.append(com.kele.serverlink.util.Lang.t(lang, "help.help", p));
        return sb.toString();
    }'''

if old_help in t:
    t = t.replace(old_help, new_help, 1)
    print("  ok: helpText multilingual")
else:
    print("  !! MISS: helpText")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
