// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.vote;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一次投票（原版 {@code Vote} 的等价实现）。
 *
 * <p>并发说明：QQ 消息在「事件单线程」处理，但结算定时任务跑在调度线程，
 * 两侧都会读写状态 —— 所有可变操作都加 {@code synchronized}（锁粒度是
 * 单个投票实例，不同投票之间互不阻塞）。
 */
public final class Vote {

    /** 类型标识。 */
    public final String voteType;
    /** 显示名。 */
    public final String displayName;
    /** 描述。 */
    public final String description;
    /** 发起人显示名。 */
    public final String initiator;
    /** 发起人 ID。 */
    public final String initiatorId;
    /** 通过线（0-1）。 */
    public final double requiredPercentage;
    /** 超时秒数。 */
    public final long timeoutSeconds;
    /** 显示序号（单调递增，永不复用）。 */
    public final int index;
    /** 创建时间（毫秒）。 */
    public final long startTime;
    /** 发起投票的群/频道 id（隔离作用域；旧调用为空串）。 */
    public final String groupId;
    /** 发起投票的平台（QQ / Telegram / Discord）。 */
    public final String platform;
    /** 隔离键：platform + ":" + groupId。 */
    public final String scopeKey;
    /** 截止时间（毫秒）。 */
    public final long deadline;

    /** 有资格投票者（快照：创建时在线且已绑定的人）。 */
    private final Set<String> eligibleVoters;
    private final Set<String> yesVotes = new LinkedHashSet<>();
    private final Set<String> noVotes = new LinkedHashSet<>();

    private volatile VoteStatus status = VoteStatus.PENDING;
    /** 结算播报是否已被认领（tick 与投票即时结算防重复播报/重复回调）。 */
    private boolean settlementReported;
    /** 通过后的动作（可为 null）。 */
    private final Runnable onPassed;
    /** 回调是否已执行（防重复关服）。 */
    private final AtomicBoolean callbackRan = new AtomicBoolean(false);

    public Vote(String voteType, String displayName, String description,
                String initiator, String initiatorId,
                Set<String> eligibleVoters, double requiredPercentage,
                long timeoutSeconds, int index, Runnable onPassed) {
        this(voteType, displayName, description, initiator, initiatorId,
                eligibleVoters, requiredPercentage, timeoutSeconds, index, onPassed,
                "", "");
    }

    public Vote(String voteType, String displayName, String description,
                String initiator, String initiatorId,
                Set<String> eligibleVoters, double requiredPercentage,
                long timeoutSeconds, int index, Runnable onPassed,
                String platform, String groupId) {
        this.voteType = voteType;
        this.displayName = displayName;
        this.description = description;
        this.initiator = initiator;
        this.initiatorId = initiatorId;
        this.eligibleVoters = new LinkedHashSet<>(eligibleVoters == null ? Set.of() : eligibleVoters);
        double pct = requiredPercentage;
        if (Double.isNaN(pct) || pct <= 0) {
            pct = 1.0;
        }
        this.requiredPercentage = Math.min(pct, 1.0);
        this.timeoutSeconds = Math.max(0, timeoutSeconds);
        this.index = index;
        this.onPassed = onPassed;
        this.platform = platform == null ? "" : platform;
        this.groupId = groupId == null ? "" : groupId;
        this.scopeKey = this.platform + ":" + this.groupId;
        this.startTime = System.currentTimeMillis();
        long span = this.timeoutSeconds > (Long.MAX_VALUE - this.startTime) / 1000L
                ? Long.MAX_VALUE - this.startTime
                : this.timeoutSeconds * 1000L;
        this.deadline = this.startTime + span;
    }

    /** 是否已到截止时间。 */
    public boolean isExpired() {
        return System.currentTimeMillis() >= deadline;
    }

    /** 在锁内检查超时：到点即终结为 TIMEOUT，决定票也不能再投。 */
    private boolean expireLocked() {
        if (status == VoteStatus.PENDING && isExpired()) {
            status = VoteStatus.TIMEOUT;
            return true;
        }
        return false;
    }

    /**
     * 锁内即时结算（通过/否决）：决定票投下的瞬间就终结，
     * 避免「已达通过线但 tick 晚到、跨过截止时间被误判超时」。
     */
    private void evaluateLocked() {
        if (status != VoteStatus.PENDING) {
            return;
        }
        int total = eligibleVoters.size();
        if (total == 0) {
            return;
        }
        int yes = yesVotes.size();
        int voted = yes + noVotes.size();
        if ((double) yes / total >= requiredPercentage) {
            status = VoteStatus.PASSED;
            return;
        }
        int remaining = total - voted;
        if ((double) (yes + remaining) / total < requiredPercentage) {
            status = VoteStatus.REJECTED;
        }
    }

    /**
     * 认领结算播报权：终态且从未播报过才返回 true（只认领一次）。
     * tick 与投票即时结算都走这里，防重复播报。
     */
    public synchronized boolean claimSettlementReport() {
        if (status == VoteStatus.PENDING || settlementReported) {
            return false;
        }
        settlementReported = true;
        return true;
    }

    /** 投票结果（新投票 / 改票 / 重复相同票）。 */
    public record CastResult(boolean success, boolean isNew, boolean isSame) {
    }

    /**
     * 投票。
     *
     * @param voterId 投票者 ID
     * @param voteYes true 赞成 / false 反对
     */
    public synchronized CastResult castVote(String voterId, boolean voteYes) {
        // 超时先终结：截止后的决定票一律不计（旧实现只在 tick 结算时
        // 才看超时，超时后、tick 前投的决定票仍能让关服投票通过）。
        expireLocked();
        if (status != VoteStatus.PENDING) {
            return new CastResult(false, false, false);
        }
        if (voterId == null || !eligibleVoters.contains(voterId)) {
            return new CastResult(false, false, false);
        }
        boolean isNew = !yesVotes.contains(voterId) && !noVotes.contains(voterId);
        boolean same = (voteYes && yesVotes.contains(voterId))
                || (!voteYes && noVotes.contains(voterId));
        if (same) {
            return new CastResult(true, false, true);
        }
        yesVotes.remove(voterId);
        noVotes.remove(voterId);
        if (voteYes) {
            yesVotes.add(voterId);
        } else {
            noVotes.add(voterId);
        }
        evaluateLocked();
        return new CastResult(true, isNew, false);
    }

    /**
     * 弃票（撤回自己已投的票）。
     *
     * @return 是否撤回了票（没投过 / 已终结 → false）
     */
    public synchronized boolean withdraw(String voterId) {
        expireLocked();
        if (status != VoteStatus.PENDING) {
            return false;
        }
        if (voterId == null || !eligibleVoters.contains(voterId)) {
            return false;
        }
        boolean had = yesVotes.remove(voterId) || noVotes.remove(voterId);
        return had;
    }

    /**
     * 结算检查。
     *
     * <p>三个终结条件，顺序与判定依据：
     * <ol>
     *   <li>同意比例 ≥ 通过线 → PASSED（提前通过，不等投完）</li>
     *   <li>即使剩余人全投赞成也达不到 → REJECTED（提前否决）</li>
     *   <li>超时 → TIMEOUT</li>
     * </ol>
     * 注意：资格名单为空时**仍然检查超时** —— 否则无人可投的投票会永久
     * 卡在 PENDING，同类型的新投票永远被「已存在进行中投票」挡住。
     *
     * @return 终结状态；仍在进行返回 {@code null}
     */
    public synchronized VoteStatus checkResult() {
        if (status != VoteStatus.PENDING) {
            return status;
        }
        // 先看超时：通过/否决已在投票瞬间即时结算（evaluateLocked），
        // 还停在 PENDING 的只可能是未达线，跨过截止即超时。
        if (expireLocked()) {
            return status;
        }
        evaluateLocked();
        return status == VoteStatus.PENDING ? null : status;
    }

    /** 管理员取消。 */
    public synchronized boolean cancel() {
        expireLocked();
        if (status != VoteStatus.PENDING) {
            return false;
        }
        status = VoteStatus.CANCELLED;
        // 取消由操作者当场播报，不再让 tick 重复播报。
        settlementReported = true;
        return true;
    }

    /** 标记执行失败（回调抛异常时）。 */
    public synchronized void markError() {
        status = VoteStatus.ERROR;
    }

    /**
     * 执行通过后的动作（只执行一次）。
     *
     * @return 是否真的执行了（false = 之前已执行过或未通过）
     */
    public boolean runCallbackOnce() {
        if (status != VoteStatus.PASSED) {
            return false;
        }
        if (!callbackRan.compareAndSet(false, true)) {
            return false;
        }
        if (onPassed != null) {
            try {
                onPassed.run();
            } catch (RuntimeException e) {
                markError();
            }
        }
        return true;
    }

    public synchronized VoteStatus status() {
        return status;
    }

    public synchronized Set<String> yesVoters() {
        return Set.copyOf(yesVotes);
    }

    public synchronized Set<String> noVoters() {
        return Set.copyOf(noVotes);
    }

    public Set<String> eligibleVoters() {
        return Collections.unmodifiableSet(eligibleVoters);
    }

    /** 进度快照（展示用）。 */
    public record Progress(int eligible, int yes, int no, int notVoted,
                           double currentPercent, long remainSeconds,
                           boolean timedOut) {
    }

    public synchronized Progress progress() {
        int total = eligibleVoters.size();
        int yes = yesVotes.size();
        int no = noVotes.size();
        long now = System.currentTimeMillis();
        long remain = Math.max(0, (deadline - now + 999) / 1000L);
        return new Progress(total, yes, no, Math.max(0, total - yes - no),
                total == 0 ? 0.0 : (double) yes / total, remain,
                now >= deadline);
    }
}
