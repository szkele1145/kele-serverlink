// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.vote;

import com.kele.serverlink.util.Lang;

/**
 * 投票状态。
 *
 * <p>与原版 MCDR 插件 {@code VoteStatus} 一一对应（含 {@code ERROR}：
 * 回调执行失败时用，便于管理员区分「投票被否决」与「投票通过但执行失败」）。
 */
public enum VoteStatus {
    /** 进行中。 */
    PENDING(Lang.t("k.57854b5e7f")),
    /** 通过。 */
    PASSED(Lang.t("k.9a566f23fb")),
    /** 否决（剩余票数已不可能达到通过线）。 */
    REJECTED(Lang.t("k.8c636ab66b")),
    /** 被管理员取消。 */
    CANCELLED(Lang.t("k.18d16df5cb")),
    /** 超时。 */
    TIMEOUT(Lang.t("k.e3c1d426e7")),
    /** 通过但执行回调失败。 */
    ERROR(Lang.t("k.f6e0fbf3a0"));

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
