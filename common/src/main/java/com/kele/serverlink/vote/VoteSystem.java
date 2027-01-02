// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.vote;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.ServerQuery;
import com.kele.serverlink.system.BoundSystem;
import com.kele.serverlink.util.Lang;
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
    private volatile List<String> yesKeywords = List.of("111", Lang.t("k.cda64d7db0"), Lang.t("k.86033a8f12"), "yes");
    private volatile List<String> noKeywords = List.of("222", Lang.t("k.c34221affa"), Lang.t("k.82cc1b1812"), "no");
    private volatile List<String> withdrawKeywords = List.of(Lang.t("k.597c5d09ba"), Lang.t("k.0961a5763e"), "abstain", "withdraw");
    private volatile List<String> deleteKeywords = List.of(Lang.t("k.e85d7119a7"), "delete_vote");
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
        VoteTypeConfig shutdown = loadType("shutdown", Lang.t("k.46285681c2"), Lang.t("k.7a6cf50b60"), "system.vote.shutdown");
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
            start = List.of(Lang.t("k.616d867a9f"));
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
        return handleKeyword(isGroup, groupId, userId, displayName, isAdmin, text,
                PLATFORM_QQ);
    }

    /**
     * 处理一条群消息里的投票关键词（v1.0.4 多通道：指定平台）。
     *
     * @param platform 平台标识（QQ / Telegram / Discord）
     */
    public String handleKeyword(boolean isGroup, String groupId, String userId,
                                String displayName, boolean isAdmin, String text,
                                String platform) {
        if (!enabled() || text == null || text.isEmpty()) {
            return null;
        }
        if (!isGroup) {
            // 投票是群内集体行为：私聊不参与（原版同样按群消息处理）
            return null;
        }
        // 平台上下文（投票资格按平台算：QQ 群只认 QQ 账号，TG 群只认 TG 账号）
        String prevPlatform = currentPlatform.get();
        currentPlatform.set(platform == null || platform.isEmpty() ? PLATFORM_QQ : platform);
        try {
            return handleKeywordInner(isGroup, groupId, userId, displayName, isAdmin, text);
        } finally {
            if (prevPlatform == null) {
                currentPlatform.remove();
            } else {
                currentPlatform.set(prevPlatform);
            }
        }
    }

    /** 当前投票所在的平台（线程级上下文）。 */
    private static final ThreadLocal<String> currentPlatform = new ThreadLocal<>();

    private String handleKeywordInner(boolean isGroup, String groupId, String userId,
                                      String displayName, boolean isAdmin, String text) {
        if (groupId == null || groupId.isBlank()) {
            // 没有群 id 就无法隔离作用域，宁可不处理也不能跨群串票。
            return null;
        }
        String platform = currentPlatform.get() == null
                ? PLATFORM_QQ : currentPlatform.get();
        String scope = platform + ":" + groupId;
        String msg = text.strip();

        // 弃票（精确匹配，可带序号：「弃票」/「弃票 1」）
        Integer idx = matchKeyword(msg, withdrawKeywords);
        if (idx != NO_MATCH) {
            return doWithdraw(scope, userId, displayName, idx);
        }

        // 删除投票（管理员，只删本群的）
        if (matchKeyword(msg, deleteKeywords) != NO_MATCH) {
            if (!isAdmin) {
                return Lang.t("k.b8e19942d1");
            }
            return doDeleteAll(scope);
        }

        // 发起投票：精确匹配
        for (VoteTypeConfig type : types) {
            if (type.matchesStart(msg)) {
                return doStart(type, false, userId, displayName, isAdmin,
                        platform, groupId, scope);
            }
        }

        // 征求模式：模糊匹配（设计如此：「要不要关服」出现在句子里即触发）
        for (VoteTypeConfig type : types) {
            if (type.matchesConsult(msg)) {
                return doStart(type, true, userId, displayName, isAdmin,
                        platform, groupId, scope);
            }
        }

        // 赞成 / 反对（精确匹配：「111abc」「yesplease」不算票）
        idx = matchKeyword(msg, yesKeywords);
        if (idx != NO_MATCH) {
            return doVote(scope, userId, displayName, true, idx);
        }
        idx = matchKeyword(msg, noKeywords);
        if (idx != NO_MATCH) {
            return doVote(scope, userId, displayName, false, idx);
        }
        return null;
    }

    /** 关键词未命中哨兵（与「命中但没带序号」的 null 区分）。 */
    private static final Integer NO_MATCH = Integer.valueOf(-1);

    /**
     * 精确匹配关键词：整条消息等于关键词，或「关键词 + 空白 + 序号」。
     * 长关键词优先，避免短词前缀抢先命中。
     *
     * @return 序号（没带序号返回 null）；未命中返回 {@link #NO_MATCH}
     */
    private static Integer matchKeyword(String msg, List<String> keywords) {
        List<String> sorted = new ArrayList<>(keywords);
        sorted.sort((a, b) -> Integer.compare(
                b == null ? 0 : b.length(), a == null ? 0 : a.length()));
        for (String kw : sorted) {
            if (kw == null || kw.isBlank()) {
                continue;
            }
            String k = kw.strip();
            if (msg.equalsIgnoreCase(k)) {
                return null;
            }
            if (msg.length() > k.length()
                    && msg.regionMatches(true, 0, k, 0, k.length())
                    && Character.isWhitespace(msg.charAt(k.length()))) {
                String rest = msg.substring(k.length()).strip();
                if (rest.matches("[0-9]{1,9}")) {
                    return Integer.valueOf(rest);
                }
            }
        }
        return NO_MATCH;
    }

    // ------------------------------------------------------------------ //
    // 动作实现
    // ------------------------------------------------------------------ //

    /** 发起投票。 */
    private String doStart(VoteTypeConfig type, boolean consult, String userId,
                           String displayName, boolean isAdmin,
                           String platform, String groupId, String scope) {
        Set<String> eligible = eligibleVoters(currentPlatform.get());

        if (!isAdmin) {
            if (!eligible.contains(userId)) {
                return Lang.t("k.b530cf8ef5");
            }
        }
        if (manager.getPendingByType(type.voteType, scope) != null) {
            return Lang.t("k.9399d66115") + type.displayName + Lang.t("k.c10eb55d65");
        }
        if (eligible.isEmpty() && (consult || !isAdmin)) {
            return Lang.t("k.8f27bbe59e");
        }

        Runnable onPassed = "shutdown".equals(type.voteType) ? () -> {
            Runnable action = shutdownAction;
            if (action != null) {
                action.run();
            }
        } : null;

        Vote vote = manager.create(type.voteType, type.displayName, type.description,
                displayName, userId, eligible, type.requiredPercentage,
                type.timeoutSeconds, onPassed, platform, groupId);
        if (vote == null) {
            return Lang.t("k.9399d66115") + type.displayName + Lang.t("k.c10eb55d65");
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
        sb.append(Lang.t("k.a69a89c868")).append(vote.index).append("】").append(type.displayName).append('\n');
        if (!type.description.isEmpty()) {
            sb.append(type.description).append('\n');
        }
        sb.append(Lang.t("k.41da20eb06")).append(displayName);
        if (consult) {
            sb.append(Lang.t("k.f5b232b412"));
        }
        sb.append('\n');
        sb.append(Lang.t("k.eca5c02983")).append(p.eligible()).append(Lang.t("k.9372f15307"))
                .append(formatPercent(type.requiredPercentage)).append(Lang.t("k.88e7804839"));
        sb.append(Lang.t("k.c90c335197")).append(type.timeoutSeconds).append(Lang.t("k.54d792fff1"));
        sb.append(Lang.t("k.df8bde4f72")).append(yesKeywords.get(0)).append(Lang.t("k.c4a3fb5e61"))
                .append(noKeywords.get(0)).append(Lang.t("k.b05327f731"))
                .append(withdrawKeywords.get(0)).append(Lang.t("k.57cb317154"));
        return sb.toString();
    }

    /** 投票（赞成/反对）。 */
    private String doVote(String scope, String userId, String displayName,
                          boolean yes, Integer index) {
        Vote vote = resolveVote(scope, index);
        if (vote == null) {
            return manager.pendingVotes(scope).isEmpty()
                    ? Lang.t("k.d253a85b53")
                    : Lang.t("k.a80751c4cf")
                    + yesKeywords.get(0) + " 1」）。";
        }
        Vote.CastResult result = vote.castVote(userId, yes);
        if (!result.success()) {
            if (vote.status() == VoteStatus.TIMEOUT) {
                return "投票 #" + vote.index + " 已超时，这一票不计。";
            }
            if (vote.eligibleVoters().contains(userId)) {
                return Lang.t("k.df99e1e675");
            }
            return Lang.t("k.e9da9c507b");
        }
        Vote.Progress p = vote.progress();
        String who = yes ? Lang.t("k.86033a8f12") : Lang.t("k.c34221affa");
        String head = result.isSame()
                ? Lang.t("k.97518bffbd") + who + Lang.t("k.22131831b8")
                : (result.isNew() ? Lang.t("k.c51127ad28") + who + Lang.t("k.e49279abc9") : Lang.t("k.8c56f50bb0") + who + Lang.t("k.e49279abc9"));
        String body = head + Lang.t("k.897ce0d82a") + vote.index + "）\n"
                + Lang.t("k.b407bdc3f0") + p.yes() + Lang.t("k.a775f757b3") + p.no() + Lang.t("k.fbc7c910ff") + p.notVoted()
                + Lang.t("k.70284d8b38") + formatPercent(p.currentPercent());
        // 投票可能因这一票立刻通过：立刻结算并播报。
        // **回调必须在这里也执行** —— 提前结算后状态已是终态，下一轮
        // tick 的 settle() 会跳过它，若只等 tick 执行动作，关服投票会
        // 显示「通过」却永远不关服（真机验证前先自查修掉）。
        VoteStatus now = vote.checkResult();
        if (now != null && now.isFinal() && vote.claimSettlementReport()) {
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
    private String doWithdraw(String scope, String userId, String displayName,
                              Integer index) {
        Vote vote = resolveVote(scope, index);
        if (vote == null) {
            return Lang.t("k.d253a85b53");
        }
        if (!vote.withdraw(userId)) {
            return Lang.t("k.19b16e623c");
        }
        Vote.Progress p = vote.progress();
        return Lang.t("k.bfafc29e89") + vote.index + Lang.t("k.87a9e7b41b") + p.yes() + Lang.t("k.a775f757b3") + p.no()
                + Lang.t("k.fbc7c910ff") + p.notVoted();
    }

    /** 管理员删除投票（scope 为 null 时全部，旧命令路径兼容）。 */
    private String doDeleteAll(String scope) {
        List<Vote> pending = manager.pendingVotes(scope);
        if (pending.isEmpty()) {
            return Lang.t("k.d253a85b53");
        }
        int n = 0;
        for (Vote v : pending) {
            if (v.cancel()) {
                n++;
            }
        }
        return Lang.t("k.831b83e6a4") + n + Lang.t("k.006ece1933");
    }

    /**
     * 多个进行中投票时按序号/类型解析目标。
     *
     * <p>规则：给了序号按序号；只有一个进行中就直接用；有多个但没法确定
     * 返回 {@code null}（由调用方提示带序号）。
     */
    private Vote resolveVote(String scope, Integer index) {
        if (index != null) {
            return manager.getPendingByIndex(index, scope);
        }
        List<Vote> pending = manager.pendingVotes(scope);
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
        String detail = Lang.t("k.b407bdc3f0") + p.yes() + Lang.t("k.a775f757b3") + p.no() + Lang.t("k.fbc7c910ff") + p.notVoted()
                + Lang.t("k.a339d3f93e") + formatPercent(p.currentPercent()) + Lang.t("k.2d615ae0b0")
                + formatPercent(vote.requiredPercentage) + "）";
        return Lang.t("k.a69a89c868") + vote.index + "】" + vote.displayName + Lang.t("k.24e2f3c57d") + status.label()
                + "\n" + detail;
    }

    /** 命令：{@code #投票 ...}（无群上下文的旧入口，列表/删除为全局）。 */
    public String handleCommand(String args, boolean isAdmin) {
        return handleCommand(args, isAdmin, null, null);
    }

    /**
     * 命令：{@code #投票 ...}（带群上下文时列表/删除只作用于本群）。
     * 调用方应优先用这个重载，避免 B 群管理员删掉 A 群的投票。
     */
    public String handleCommand(String args, boolean isAdmin,
                                String groupId, String platform) {
        String scope = groupId == null || groupId.isBlank() ? null
                : (platform == null || platform.isBlank() ? PLATFORM_QQ : platform)
                        + ":" + groupId;
        String arg = args == null ? "" : args.trim();
        if (!enabled()) {
            return Lang.t("k.61af8ccb46");
        }
        if (arg.isEmpty() || arg.equals("帮助") || arg.equals("help")) {
            return helpText();
        }
        switch (arg) {
            case "列表":
            case "list":
                return listText(scope);
            case "类型":
            case "types":
                return typesText();
            case "删除":
            case "delete": {
                if (!isAdmin) {
                    return Lang.t("k.b8e19942d1");
                }
                return doDeleteAll(scope);
            }
            default:
                return Lang.t("k.dd7b780afe") + helpText();
        }
    }

    /** 列表：进行中 + 最近结束（scope 非 null 时只列本群）。 */
    private String listText(String scope) {
        List<Vote> all = manager.allVotes();
        if (scope != null) {
            all.removeIf(v -> !v.scopeKey.equals(scope));
        }
        if (all.isEmpty()) {
            return Lang.t("k.6594240622");
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.66a97d9cd4"));
        for (Vote v : all) {
            Vote.Progress p = v.progress();
            sb.append("#").append(v.index).append(" [").append(v.status().label()).append("] ")
                    .append(v.displayName).append(Lang.t("k.ad9908af01")).append(v.initiator).append("）")
                    .append(Lang.t("k.c66b20e5b6")).append(p.yes()).append("/").append(p.eligible());
            if (v.status() == VoteStatus.PENDING) {
                sb.append(Lang.t("k.85168df6fd")).append(p.remainSeconds()).append("s");
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /** 类型列表。 */
    private String typesText() {
        if (types.isEmpty()) {
            return Lang.t("k.e3eb510145");
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.85ea3f073f"));
        for (VoteTypeConfig t : types) {
            sb.append("· ").append(t.displayName).append("（").append(t.voteType).append("）")
                    .append(Lang.t("k.6057886880")).append(formatPercent(t.requiredPercentage))
                    .append(Lang.t("k.db118dd7ce")).append(t.timeoutSeconds).append("s\n")
                    .append(Lang.t("k.4c1cb18035")).append(String.join(" / ", t.startKeywords)).append('\n');
            if (!t.consultKeywords.isEmpty()) {
                sb.append(Lang.t("k.6760d60612")).append(String.join(" / ", t.consultKeywords)).append('\n');
            }
        }
        return sb.toString().trim();
    }

    /** 帮助。 */
    public String helpText() {
        return String.join("\n",
                Lang.t("k.719c185156"),
                Lang.t("k.4f0b9e2853"),
                "· " + String.join(" / ", firstOf(types, true)) + Lang.t("k.f95485a1c8"),
                "· " + String.join(" / ", yesKeywords) + Lang.t("k.dd5ebc3ecb"),
                "· " + String.join(" / ", noKeywords) + Lang.t("k.2507aed810"),
                "· " + String.join(" / ", withdrawKeywords) + Lang.t("k.cee394d60e"),
                Lang.t("k.172ad7b81b") + yesKeywords.get(0) + " 1」",
                "",
                Lang.t("k.7be1526188"),
                Lang.t("k.c708a117fe"),
                Lang.t("k.d04c0a4d3b"),
                Lang.t("k.50b7f2c3de"),
                "",
                Lang.t("k.3bb0ba3c1e"));
    }

    /** 取某类型的发起关键词（帮助文本用）；没有类型时给占位。 */
    private static List<String> firstOf(List<VoteTypeConfig> list, boolean start) {
        if (list.isEmpty()) {
            return List.of(Lang.t("k.00c92f627e"));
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
     * 计算有资格投票者（某平台的账号 id 集合）。
     *
     * <p>规则：在线 **且** 已绑定。未绑定的在线玩家**跳过**，不影响别人
     * （原版旧实现直接 return 空集合，一个人没绑定就让全员失去资格）。
     *
     * <p>v1.0.4：投票按平台隔离 —— QQ 群的投票只认 QQ 账号，TG 群的
     * 投票只认 TG 账号（绑定系统本来就按平台分组）。
     */
    public Set<String> eligibleVoters(String platform) {
        Set<String> eligible = new LinkedHashSet<>();
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            return eligible;
        }
        String plat = platform == null || platform.isEmpty() ? PLATFORM_QQ : platform;
        List<String> online = ServerQuery.onlinePlayers(server);
        for (String name : online) {
            BoundSystem.Player p = boundSystem.findByName(name);
            if (p == null) {
                continue;
            }
            for (String account : p.accounts.getOrDefault(plat, List.of())) {
                if (account != null && !account.isEmpty()) {
                    eligible.add(account);
                }
            }
        }
        return eligible;
    }

    /** 兼容旧调用（按 QQ 平台）。 */
    public Set<String> eligibleVoters() {
        return eligibleVoters(PLATFORM_QQ);
    }

    /** 管理器（供上层查询/测试）。 */
    public VoteManager manager() {
        return manager;
    }
}
