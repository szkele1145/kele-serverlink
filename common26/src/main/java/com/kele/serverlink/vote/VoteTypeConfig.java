// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PF-GUGUBot v2.2.4 by ServerLink contributors, 2026-12-05.
// See LICENSE for authors, upstream files and changes.
package com.kele.serverlink.vote;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 投票类型配置（原版 {@code VoteTypeConfig} 的等价实现）。
 *
 * <p>一个「类型」= 一组触发关键词 + 通过线 + 超时 + 通过后的动作。
 * 类型由配置声明（目前内置 {@code shutdown} 关服投票，自定义类型可后续
 * 通过配置文件追加）。
 */
public final class VoteTypeConfig {

    /** 类型标识（唯一），如 {@code shutdown}。 */
    public final String voteType;
    /** 显示名。 */
    public final String displayName;
    /** 描述（回复里展示的这是什么投票）。 */
    public final String description;
    /** 通过所需的同意比例（0.0-1.0，1.0 = 全员同意）。 */
    public final double requiredPercentage;
    /** 超时秒数。 */
    public final long timeoutSeconds;
    /** 触发发起投票的关键词（精确匹配整条消息）。 */
    public final List<String> startKeywords;
    /** 征求模式关键词（消息**包含**即触发，发起人不自动投票）。 */
    public final List<String> consultKeywords;
    /** 是否启用。 */
    public final boolean enabled;

    public VoteTypeConfig(String voteType,
                          String displayName,
                          String description,
                          double requiredPercentage,
                          long timeoutSeconds,
                          List<String> startKeywords,
                          List<String> consultKeywords,
                          boolean enabled) {
        this.voteType = voteType == null ? "" : voteType;
        this.displayName = displayName == null || displayName.isEmpty() ? this.voteType : displayName;
        this.description = description == null ? "" : description;
        // 通过率钳制到 (0,1]：0 会让任何投票立刻通过（配置写错就绕过表决）
        double pct = requiredPercentage;
        if (Double.isNaN(pct) || pct <= 0) {
            pct = 1.0;
        }
        this.requiredPercentage = Math.min(pct, 1.0);
        // 超时下限 10s：0/负值会让投票创建即超时，用户以为命令没生效
        this.timeoutSeconds = Math.max(timeoutSeconds, 10);
        this.startKeywords = Collections.unmodifiableList(
                new ArrayList<>(startKeywords == null ? List.of() : startKeywords));
        this.consultKeywords = Collections.unmodifiableList(
                new ArrayList<>(consultKeywords == null ? List.of() : consultKeywords));
        this.enabled = enabled;
    }

    /** 该类型的全部触发关键词（精确 + 模糊）。 */
    public List<String> allKeywords() {
        List<String> all = new ArrayList<>(startKeywords);
        all.addAll(consultKeywords);
        return all;
    }

    /** 是否精确触发（整条消息等于关键词，忽略首尾空白与英文大小写）。 */
    public boolean matchesStart(String text) {
        if (text == null) {
            return false;
        }
        String t = text.strip();
        for (String kw : startKeywords) {
            if (kw != null && !kw.isBlank() && kw.strip().equalsIgnoreCase(t)) {
                return true;
            }
        }
        return false;
    }

    /** 是否模糊触发（消息包含征求意见关键词，且不完全相等）。 */
    public boolean matchesConsult(String text) {
        for (String kw : consultKeywords) {
            if (!kw.isEmpty() && text.contains(kw) && !text.equals(kw)) {
                return true;
            }
        }
        return false;
    }
}
