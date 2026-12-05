package com.kele.serverlink.vote;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.ServerQuery;
import com.kele.serverlink.system.BoundSystem;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 投票系统（原版 {@code VoteSystem} 的等价实现）。
 *
 * <p>交互形态与原版一致：**关键词驱动**为主（群里发「关服」发起、
 * 别人发「同意」/「反对」投票），命令用于查看与清理。
 *
 * <h2>资格规则</h2>
 * 有投票资格 = 在线 **且** 已绑定 QQ。未绑定的在线玩家只是「没资格」，
 * **不能**因此让整个名单作废（原版踩过的坑：一个人没绑定就全员失去资格）。
 *
 * <h2>线程</h2>
 * 关键词/命令处理跑在 QQ 事件线程（单线程，保序）；结算 {@link #tick()}
 * 跑在调度线程。投票实例内部状态由自身锁保护。
 */
public final class VoteSystem {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Vote");

    /** 配置里的 QQ 平台键（绑定数据按 source_name 存放，见 BoundSystem）。 */
    private static final String PLATFORM_QQ = "QQ";

    private final YamlConfig config;
    private final BoundSystem boundSystem;
    private final Supplier<MinecraftServer> serverSupplier;
    private final VoteManager manager = new VoteManager();

    /** 全局关键词（配置可覆盖）。 */
    private volatile List<String> yesKeywords = List.of("111", "同意", "赞成", "yes");
    private volatile List<String> noKeywords = List.of("222", "反对", "拒绝", "no");
    private volatile List<String> withdrawKeywords = List.of("弃票", "撤回", "abstain", "withdraw");
    private volatile List<String> deleteKeywords = List.of("删除投票", "delete_vote");
    /** 已注册的投票类型（类型标识 → 配置）。 */
    private volatile List<VoteTypeConfig> types = List.of();

    /** 关服请求回调（由主类注入：广播 + 真正关服）。 */
    private volatile Runnable shutdownAction;

    public VoteSystem(YamlConfig config, BoundSystem boundSystem,
                      Supplier<MinecraftServer> serverSupplier) {
        this.config = config;
        this.boundSystem = boundSystem;
        this.serverSupplier = serverSupplier;
        reload();
    }

    /** 注入关服动作（投票通过后执行）。 */
    public void setShutdownAction(Runnable action) {
        this.shutdownAction = action;
    }

    /** 是否启用。 */
    public boolean enabled() {
        return config.getBoolean("system.vote.enable", false);
    }

    /**
     * 重读配置（热重载调用）。
     *
     * <p>关键词与类型全量重建；**进行中的投票保留**（用户改了通过率不该
     * 让正在投的票凭空消失）—— 与原版 reload_config 语义一致。
     */
    public void reload() {
        List<String> yes = config.getIdList("system.vote.keywords.yes");
        List<String> no = config.getIdList("system.vote.keywords.no");
        List<String> withdraw = config.getIdList("system.vote.keywords.withdraw");
        List<String> delete = config.getIdList("system.vote.keywords.delete");
        if (!yes.isEmpty()) {
            yesKeywords = yes;
        }
        if (!no.isEmpty()) {
            noKeywords = no;
        }
        if (!withdraw.isEmpty()) {
            withdrawKeywords = withdraw;
        }
        if (!delete.isEmpty()) {
            deleteKeywords = delete;
        }

        List<VoteTypeConfig> loaded = new ArrayList<>();
        VoteTypeConfig shutdown = loadType("shutdown", "关服投票", "关闭服务器", "system.vote.shutdown");
        if (shutdown != null) {
            loaded.add(shutdown);
        }
        types = List.copyOf(loaded);
        LOGGER.info("[投票] 已加载 {} 个投票类型（{}）", types.size(), enabled() ? "启用" : "禁用");
    }

    /**
     * 从配置加载一个投票类型。
     *
     * @return 未启用返回 {@code null}
     */
    private VoteTypeConfig loadType(String type, String displayName, String description, String path) {
        if (!config.getBoolean(path + ".enable", true)) {
            return null;
        }
        double pct = config.getDouble(path + ".required_percentage", 1.0);
        long timeout = config.getInt(path + ".timeout", 300);
        List<String> start = config.getIdList(path + ".keywords.start");
        List<String> consult = config.getIdList(path + ".keywords.consult");
        if (start.isEmpty()) {
            start = List.of("关服");
        }
        return new VoteTypeConfig(type, displayName, description, pct, timeout, start, consult, true);
    }

    /** 投票类型列表（供 #投票 类型 展示）。 */
    public List<VoteTypeConfig> types() {
        return types;
    }

    // ------------------------------------------------------------------ //
    // 关键词入口（非命令消息）
    // ------------------------------------------------------------------ //

    /**
     * 处理一条群消息里的投票关键词。
     *
     * <p>检测顺序与原版一致：弃票 → 删除（管理员）→ 发起（精确）→
     * 征求（模糊）→ 赞成 → 反对。顺序有语义：先处理「弃票」避免
     * 「弃票」里的字被当成别的关键词。
     *
     * @return 回复文本（{@code null} = 不是投票相关消息，交回上层继续处理）
     */
    public String handleKeyword(boolean isGroup, String groupId, String userId,
                                String displayName, boolean isAdmin, String text) {
        if (!enabled() || text == null || text.isEmpty()) {
            return null;
        }
        if (!isGroup) {
            // 投票是群内集体行为：私聊不参与（原版同样按群消息处理）
            return null;
        }

        // 弃票
        for (String kw : withdrawKeywords) {
            if (!kw.isEmpty() && text.startsWith(kw)) {
                return doWithdraw(userId, displayName, extractIndex(text, kw));
            }
        }

        // 删除投票（管理员）
        for (String kw : deleteKeywords) {
            if (kw.equals(text)) {
                if (!isAdmin) {
                    return "仅管理员可删除投票。";
                }
                return doDeleteAll();
            }
        }

        // 发起投票：精确匹配
        for (VoteTypeConfig type : types) {
            if (type.matchesStart(text)) {
                return doStart(type, false, userId, displayName, isAdmin);
            }
        }

        // 征求模式：模糊匹配
        for (VoteTypeConfig type : types) {
            if (type.matchesConsult(text)) {
                return doStart(type, true, userId, displayName, isAdmin);
            }
        }

        // 赞成 / 反对
        for (String kw : yesKeywords) {
            if (!kw.isEmpty() && text.startsWith(kw)) {
                return doVote(userId, displayName, true, extractIndex(text, kw));
            }
        }
        for (String kw : noKeywords) {
            if (!kw.isEmpty() && text.startsWith(kw)) {
                return doVote(userId, displayName, false, extractIndex(text, kw));
            }
        }
        return null;
    }

    /** 从「同意 1」里取出序号 1。 */
    private static Integer extractIndex(String text, String keyword) {
        String rest = text.substring(keyword.length()).trim();
        if (rest.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(rest);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ //
    // 动作实现
    // ------------------------------------------------------------------ //

    /** 发起投票。 */
    private String doStart(VoteTypeConfig type, boolean consult, String userId,
                           String displayName, boolean isAdmin) {
        Set<String> eligible = eligibleVoters();

        if (!isAdmin) {
            if (!eligible.contains(userId)) {
                return "你当前没有投票资格（需要在服务器内且已绑定游戏账号）。";
            }
        }
        if (manager.getPendingByType(type.voteType) != null) {
            return "已有进行中的「" + type.displayName + "」投票。";
        }
        if (eligible.isEmpty() && (consult || !isAdmin)) {
            return "当前没有有资格的投票者（需要玩家在线且已绑定游戏账号）。";
        }

        Runnable onPassed = "shutdown".equals(type.voteType) ? () -> {
            Runnable action = shutdownAction;
            if (action != null) {
                action.run();
            }
        } : null;

        Vote vote = manager.create(type.voteType, type.displayName, type.description,
                displayName, userId, eligible, type.requiredPercentage,
                type.timeoutSeconds, onPassed);
        if (vote == null) {
            return "已有进行中的「" + type.displayName + "」投票。";
        }

        // 非征求模式：发起人自动投赞成票（管理员发起且不在名单时先加入）
        if (!consult) {
            Vote.CastResult r = vote.castVote(userId, true);
            if (!r.success() && isAdmin) {
                LOGGER.info("[投票] 发起人 {} 不在资格名单内，发起票未计入（管理员发起）", displayName);
            }
        }

        Vote.Progress p = vote.progress();
        StringBuilder sb = new StringBuilder();
        sb.append("【投票 #").append(vote.index).append("】").append(type.displayName).append('\n');
        if (!type.description.isEmpty()) {
            sb.append(type.description).append('\n');
        }
        sb.append("发起人：").append(displayName);
        if (consult) {
            sb.append("（征求模式：发起人不计入赞成）");
        }
        sb.append('\n');
        sb.append("有资格：").append(p.eligible()).append(" 人，需要 ")
                .append(formatPercent(type.requiredPercentage)).append(" 同意\n");
        sb.append("限时 ").append(type.timeoutSeconds).append(" 秒\n");
        sb.append("发送「").append(yesKeywords.get(0)).append("」赞成 / 「")
                .append(noKeywords.get(0)).append("」反对 / 「")
                .append(withdrawKeywords.get(0)).append("」弃票");
        return sb.toString();
    }

    /** 投票（赞成/反对）。 */
    private String doVote(String userId, String displayName, boolean yes, Integer index) {
        Vote vote = resolveVote(index);
        if (vote == null) {
            return manager.pendingVotes().isEmpty()
                    ? "当前没有进行中的投票。"
                    : "有多个进行中的投票，请带上序号（例如：「"
                    + yesKeywords.get(0) + " 1」）。";
        }
        Vote.CastResult result = vote.castVote(userId, yes);
        if (!result.success()) {
            if (vote.eligibleVoters().contains(userId)) {
                return "该投票已结束。";
            }
            return "你不在本次投票的资格名单里（需要在服务器内且已绑定）。";
        }
        Vote.Progress p = vote.progress();
        String who = yes ? "赞成" : "反对";
        String head = result.isSame()
                ? "你已经投过" + who + "票了"
                : (result.isNew() ? "已记录你的" + who + "票" : "已改为" + who + "票");
        String body = head + "（投票 #" + vote.index + "）\n"
                + "赞成 " + p.yes() + " / 反对 " + p.no() + " / 未投 " + p.notVoted()
                + "，当前同意 " + formatPercent(p.currentPercent());
        // 投票可能因这一票立刻通过：立刻结算并播报。
        // **回调必须在这里也执行** —— 提前结算后状态已是终态，下一轮
        // tick 的 settle() 会跳过它，若只等 tick 执行动作，关服投票会
        // 显示「通过」却永远不关服（真机验证前先自查修掉）。
        VoteStatus now = vote.checkResult();
        if (now != null && now.isFinal()) {
            if (now == VoteStatus.PASSED) {
                runPassedAction(vote);
            }
            return body + "\n" + settleOne(vote, now);
        }
        return body;
    }

    /** 执行投票通过后的动作（幂等，只执行一次）。 */
    private void runPassedAction(Vote vote) {
        if (vote.runCallbackOnce()) {
            if ("shutdown".equals(vote.voteType)) {
                LOGGER.warn("[投票] 关服投票通过，执行关服");
            }
        }
    }

    /** 弃票。 */
    private String doWithdraw(String userId, String displayName, Integer index) {
        Vote vote = resolveVote(index);
        if (vote == null) {
            return "当前没有进行中的投票。";
        }
        if (!vote.withdraw(userId)) {
            return "你没有可撤回的票。";
        }
        Vote.Progress p = vote.progress();
        return "已弃票（投票 #" + vote.index + "）\n赞成 " + p.yes() + " / 反对 " + p.no()
                + " / 未投 " + p.notVoted();
    }

    /** 管理员删除所有投票。 */
    private String doDeleteAll() {
        List<Vote> pending = manager.pendingVotes();
        if (pending.isEmpty()) {
            return "当前没有进行中的投票。";
        }
        int n = 0;
        for (Vote v : pending) {
            if (v.cancel()) {
                n++;
            }
        }
        return "已取消 " + n + " 个进行中的投票。";
    }

    /**
     * 多个进行中投票时按序号/类型解析目标。
     *
     * <p>规则：给了序号按序号；只有一个进行中就直接用；有多个但没法确定
     * 返回 {@code null}（由调用方提示带序号）。
     */
    private Vote resolveVote(Integer index) {
        if (index != null) {
            return manager.getPendingByIndex(index);
        }
        List<Vote> pending = manager.pendingVotes();
        if (pending.size() == 1) {
            return pending.get(0);
        }
        return null;
    }

    // ------------------------------------------------------------------ //
    // 结算
    // ------------------------------------------------------------------ //

    /**
     * 周期性结算（由调度任务每秒调用）。
     *
     * @return 需要播报到群里的结果消息（每条一行）
     */
    public List<String> tick() {
        if (!enabled()) {
            return List.of();
        }
        List<String> messages = new ArrayList<>();
        for (Vote vote : manager.settle()) {
            VoteStatus st = vote.status();
            messages.add(settleOne(vote, st));
            if (st == VoteStatus.PASSED && "shutdown".equals(vote.voteType)) {
                // 通过后执行动作（只执行一次）
                if (vote.runCallbackOnce()) {
                    LOGGER.warn("[投票] 关服投票通过，执行关服");
                }
            }
        }
        return messages;
    }

    /** 生成单个投票的结果文本。 */
    private String settleOne(Vote vote, VoteStatus status) {
        Vote.Progress p = vote.progress();
        String detail = "赞成 " + p.yes() + " / 反对 " + p.no() + " / 未投 " + p.notVoted()
                + "（同意 " + formatPercent(p.currentPercent()) + "，需要 "
                + formatPercent(vote.requiredPercentage) + "）";
        return "【投票 #" + vote.index + "】" + vote.displayName + " 结果：" + status.label()
                + "\n" + detail;
    }

    /** 命令：{@code #投票 ...}。 */
    public String handleCommand(String args, boolean isAdmin) {
        String arg = args == null ? "" : args.trim();
        if (!enabled()) {
            return "投票系统未启用（system.vote.enable = false）。";
        }
        if (arg.isEmpty() || arg.equals("帮助") || arg.equals("help")) {
            return helpText();
        }
        switch (arg) {
            case "列表":
            case "list":
                return listText();
            case "类型":
            case "types":
                return typesText();
            case "删除":
            case "delete": {
                if (!isAdmin) {
                    return "仅管理员可删除投票。";
                }
                return doDeleteAll();
            }
            default:
                return "未知子命令。\n" + helpText();
        }
    }

    /** 列表：进行中 + 最近结束。 */
    private String listText() {
        List<Vote> all = manager.allVotes();
        if (all.isEmpty()) {
            return "暂无投票记录。";
        }
        StringBuilder sb = new StringBuilder("投票列表：\n");
        for (Vote v : all) {
            Vote.Progress p = v.progress();
            sb.append("#").append(v.index).append(" [").append(v.status().label()).append("] ")
                    .append(v.displayName).append("（发起：").append(v.initiator).append("）")
                    .append(" 赞成 ").append(p.yes()).append("/").append(p.eligible());
            if (v.status() == VoteStatus.PENDING) {
                sb.append(" 剩余 ").append(p.remainSeconds()).append("s");
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /** 类型列表。 */
    private String typesText() {
        if (types.isEmpty()) {
            return "没有可用的投票类型。";
        }
        StringBuilder sb = new StringBuilder("投票类型：\n");
        for (VoteTypeConfig t : types) {
            sb.append("· ").append(t.displayName).append("（").append(t.voteType).append("）")
                    .append(" 需要 ").append(formatPercent(t.requiredPercentage))
                    .append(" 同意，限时 ").append(t.timeoutSeconds).append("s\n")
                    .append("  发起关键词：").append(String.join(" / ", t.startKeywords)).append('\n');
            if (!t.consultKeywords.isEmpty()) {
                sb.append("  征求关键词：").append(String.join(" / ", t.consultKeywords)).append('\n');
            }
        }
        return sb.toString().trim();
    }

    /** 帮助。 */
    public String helpText() {
        return String.join("\n",
                "「投票系统」",
                "群里直接发关键词即可：",
                "· " + String.join(" / ", firstOf(types, true)) + "  发起投票",
                "· " + String.join(" / ", yesKeywords) + "  投赞成票",
                "· " + String.join(" / ", noKeywords) + "  投反对票",
                "· " + String.join(" / ", withdrawKeywords) + "  弃票",
                "· 多个投票同时进行时带序号：「" + yesKeywords.get(0) + " 1」",
                "",
                "命令：",
                "#投票 列表    查看进行中与最近结束的投票",
                "#投票 类型    查看可用投票类型与关键词",
                "#投票 删除    取消所有进行中的投票（管理员）",
                "",
                "资格：需要在服务器内且已绑定游戏账号。");
    }

    /** 取某类型的发起关键词（帮助文本用）；没有类型时给占位。 */
    private static List<String> firstOf(List<VoteTypeConfig> list, boolean start) {
        if (list.isEmpty()) {
            return List.of("（无）");
        }
        return start ? list.get(0).startKeywords : list.get(0).consultKeywords;
    }

    private static String formatPercent(double v) {
        return String.format(Locale.ROOT, "%.0f%%", v * 100);
    }

    // ------------------------------------------------------------------ //
    // 资格名单
    // ------------------------------------------------------------------ //

    /**
     * 计算有资格投票者（QQ 号集合）。
     *
     * <p>规则：在线 **且** 已绑定。未绑定的在线玩家**跳过**，不影响别人
     * （原版旧实现直接 return 空集合，一个人没绑定就让全员失去资格）。
     */
    public Set<String> eligibleVoters() {
        Set<String> eligible = new LinkedHashSet<>();
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            return eligible;
        }
        List<String> online = ServerQuery.onlinePlayers(server);
        for (String name : online) {
            BoundSystem.Player p = boundSystem.findByName(name);
            if (p == null) {
                continue;
            }
            for (String account : p.accounts.getOrDefault(PLATFORM_QQ, List.of())) {
                if (account != null && !account.isEmpty()) {
                    eligible.add(account);
                }
            }
        }
        return eligible;
    }

    /** 管理器（供上层查询/测试）。 */
    public VoteManager manager() {
        return manager;
    }
}
