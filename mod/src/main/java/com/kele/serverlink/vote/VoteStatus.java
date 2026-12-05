package com.kele.serverlink.vote;

/**
 * 投票状态。
 *
 * <p>与原版 MCDR 插件 {@code VoteStatus} 一一对应（含 {@code ERROR}：
 * 回调执行失败时用，便于管理员区分「投票被否决」与「投票通过但执行失败」）。
 */
public enum VoteStatus {
    /** 进行中。 */
    PENDING("进行中"),
    /** 通过。 */
    PASSED("通过"),
    /** 否决（剩余票数已不可能达到通过线）。 */
    REJECTED("否决"),
    /** 被管理员取消。 */
    CANCELLED("取消"),
    /** 超时。 */
    TIMEOUT("超时"),
    /** 通过但执行回调失败。 */
    ERROR("执行失败");

    private final String label;

    VoteStatus(String label) {
        this.label = label;
    }

    /** 中文显示名（回复与状态展示用）。 */
    public String label() {
        return label;
    }

    /** 是否已终结（不再接受投票）。 */
    public boolean isFinal() {
        return this != PENDING;
    }
}
