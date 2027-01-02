// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.vote;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 投票管理器（原版 {@code VoteManager} 的等价实现）。
 *
 * <p>职责：创建投票（同类型唯一）、按 id/序号/类型查询、投票、删除、
 * 结算。终结的投票**保留一段历史**（最近 20 条）供 {@code #投票 列表}
 * 回看，超过则淘汰最旧的。
 */
public final class VoteManager {

    /** 进行中 + 最近结束的投票（按 id）。 */
    private final Map<String, Vote> votes = new ConcurrentHashMap<>();
    /** 已终结投票的保留上限（防止长时间运行内存增长）。 */
    private static final int MAX_FINISHED = 20;

    private final AtomicInteger voteCounter = new AtomicInteger();
    /** 显示序号：单调递增、永不复用（结束的序号不会被新投票占用）。 */
    private final AtomicInteger indexCounter = new AtomicInteger();

    /**
     * 创建投票。
     *
     * @return 新投票；同类型已有进行中的投票返回 {@code null}
     */
    public synchronized Vote create(String voteType, String displayName, String description,
                                     String initiator, String initiatorId,
                                     Set<String> eligibleVoters, double requiredPercentage,
                                     long timeoutSeconds, Runnable onPassed) {
        return create(voteType, displayName, description, initiator, initiatorId,
                eligibleVoters, requiredPercentage, timeoutSeconds, onPassed, "", "");
    }

    /**
     * 创建投票（按平台+群隔离：同类型唯一只在同一作用域内成立，
     * A 群的关服投票不挡 B 群发起、B 群也不能投 A 群的票）。
     */
    public synchronized Vote create(String voteType, String displayName, String description,
                                     String initiator, String initiatorId,
                                     Set<String> eligibleVoters, double requiredPercentage,
                                     long timeoutSeconds, Runnable onPassed,
                                     String platform, String groupId) {
        String scope = (platform == null ? "" : platform) + ":"
                + (groupId == null ? "" : groupId);
        for (Vote v : votes.values()) {
            if (v.voteType.equals(voteType) && v.scopeKey.equals(scope)) {
                v.checkResult(); // 已超时的先终结，不挡新投票
                if (v.status() == VoteStatus.PENDING) {
                    return null;
                }
            }
        }
        int index = indexCounter.incrementAndGet();
        String id = voteType + "_" + voteCounter.incrementAndGet() + "_" + System.currentTimeMillis();
        Vote vote = new Vote(voteType, displayName, description, initiator, initiatorId,
                eligibleVoters, requiredPercentage, timeoutSeconds, index, onPassed,
                platform, groupId);
        votes.put(id, vote);
        // 创建时也淘汰：终结不只发生在 settle()（提前通过走 doVote、
        // 取消走 delete），只靠 settle 淘汰会让历史无界增长。
        // 自测抓到：直接 checkResult() 终结的投票不会被 settle 路径淘汰。
        pruneFinished();
        return vote;
    }

    /** 按 id 查。 */
    public Vote get(String voteId) {
        return voteId == null ? null : votes.get(voteId);
    }

    /** 按显示序号查（只在进行中的里找 —— 序号是给用户投票时指认用的）。 */
    public Vote getPendingByIndex(int index) {
        return getPendingByIndex(index, null);
    }

    /** 按序号 + 作用域查（scopeKey 为 null 时不限作用域，兼容旧调用）。 */
    public Vote getPendingByIndex(int index, String scopeKey) {
        for (Vote v : votes.values()) {
            if (v.index != index) {
                continue;
            }
            if (scopeKey != null && !v.scopeKey.equals(scopeKey)) {
                continue;
            }
            v.checkResult();
            if (v.status() == VoteStatus.PENDING) {
                return v;
            }
        }
        return null;
    }

    /** 同类型的进行中投票。 */
    public Vote getPendingByType(String voteType) {
        return getPendingByType(voteType, null);
    }

    /** 同类型 + 同作用域的进行中投票。 */
    public Vote getPendingByType(String voteType, String scopeKey) {
        for (Vote v : votes.values()) {
            if (!v.voteType.equals(voteType)) {
                continue;
            }
            if (scopeKey != null && !v.scopeKey.equals(scopeKey)) {
                continue;
            }
            v.checkResult();
            if (v.status() == VoteStatus.PENDING) {
                return v;
            }
        }
        return null;
    }

    /** 进行中的投票（按序号升序）。 */
    public List<Vote> pendingVotes() {
        return pendingVotes(null);
    }

    /** 指定作用域内进行中的投票（scopeKey 为 null 时全部）。 */
    public List<Vote> pendingVotes(String scopeKey) {
        List<Vote> list = new ArrayList<>();
        for (Vote v : votes.values()) {
            if (scopeKey != null && !v.scopeKey.equals(scopeKey)) {
                continue;
            }
            v.checkResult();
            if (v.status() == VoteStatus.PENDING) {
                list.add(v);
            }
        }
        list.sort((a, b) -> Integer.compare(a.index, b.index));
        return list;
    }

    /** 全部投票（含已结束，按序号升序）。 */
    public List<Vote> allVotes() {
        List<Vote> list = new ArrayList<>(votes.values());
        list.sort((a, b) -> Integer.compare(a.index, b.index));
        return list;
    }

    /**
     * 投票并结算。
     *
     * @return 投票结果；投票对象不存在返回 {@code null}
     */
    public Vote.CastResult cast(Vote vote, String voterId, boolean voteYes) {
        return vote.castVote(voterId, voteYes);
    }

    /** 删除（管理员）。 */
    public synchronized boolean delete(String voteId) {
        Vote v = votes.get(voteId);
        if (v == null) {
            return false;
        }
        v.cancel();
        votes.remove(voteId);
        return true;
    }

    /** 删除所有已结束的投票。 */
    public synchronized int deleteFinished() {
        int removed = 0;
        for (Map.Entry<String, Vote> e : new LinkedHashMap<>(votes).entrySet()) {
            if (e.getValue().status().isFinal()) {
                votes.remove(e.getKey());
                removed++;
            }
        }
        return removed;
    }

    /**
     * 结算所有进行中的投票。
     *
     * <p>由调度任务周期调用（每秒一次）：检查超时/提前通过/不可能通过，
     * 终结的投票执行回调并淘汰多余历史。
     *
     * @return 本轮终结的投票列表（供调用方播报结果）
     */
    public List<Vote> settle() {
        List<Vote> finished = new ArrayList<>();
        for (Vote v : new ArrayList<>(votes.values())) {
            v.checkResult();
            // 决定票即时终结的投票也在这里播报（认领制防与即时结算重复）。
            if (v.status().isFinal() && v.claimSettlementReport()) {
                finished.add(v);
            }
        }
        pruneFinished();
        return finished;
    }

    /** 淘汰超额历史（保留最近 {@link #MAX_FINISHED} 条已结束投票）。 */
    private synchronized void pruneFinished() {
        List<Vote> finished = new ArrayList<>();
        for (Vote v : votes.values()) {
            if (v.status().isFinal()) {
                finished.add(v);
            }
        }
        if (finished.size() <= MAX_FINISHED) {
            return;
        }
        finished.sort((a, b) -> Integer.compare(a.index, b.index));
        int toRemove = finished.size() - MAX_FINISHED;
        for (int i = 0; i < toRemove; i++) {
            votes.remove(idOf(finished.get(i)));
        }
    }

    private String idOf(Vote target) {
        for (Map.Entry<String, Vote> e : votes.entrySet()) {
            if (e.getValue() == target) {
                return e.getKey();
            }
        }
        return null;
    }

    /** 清空（热重载/停服时）。 */
    public synchronized void clear() {
        votes.clear();
        voteCounter.set(0);
        indexCounter.set(0);
    }
}
