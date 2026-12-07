# -*- coding: utf-8 -*-
"""卡顿判定：TPS < 阈值 或 平均 tick 耗时 > 阈值，任一满足即算卡顿。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


edit(r"system\Announcer.java", [
    # 1) 阈值默认值 + 新增 ms 阈值
    ('''        double threshold = config.getDouble("system.lag_alert.tps_threshold", 15.0);
        if (threshold <= 0) {
            threshold = 1.0;
        }
        if (threshold > 20) {
            threshold = 20;
        }
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 10);
        if (needSeconds < 1) {
            needSeconds = 1;
        }''',
     '''        // TPS 阈值：默认 17（20 是满速，17 已经明显掉档）
        double threshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        if (threshold <= 0) {
            threshold = 1.0;
        }
        if (threshold > 20) {
            threshold = 20;
        }
        // 单 tick 耗时阈值：默认 100ms（超过 50ms 的两倍，tick 必然在堆积）
        double msThreshold = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
        if (msThreshold <= 0) {
            msThreshold = 100.0;
        }
        // 持续多久才算卡顿：默认 2 秒
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);
        if (needSeconds < 1) {
            needSeconds = 1;
        }''', "thresholds"),

    # 2) 判定条件：两者任一
    ('''        boolean lagging = stats.isLagging() && stats.tps < threshold;''',
     '''        // **两个条件任一满足即算卡顿**：
        //   1) TPS 低于阈值（默认 17）
        //   2) 平均每 tick 耗时超过阈值（默认 100ms）
        // 只看 TPS 的话，遇到「单 tick 巨慢但平均被稀释」的情况会漏判；
        // 只看耗时的话，短时抖动又会误报。两个一起看更稳。
        boolean lagging = stats.samples > 0
                && (stats.tps < threshold || stats.averageMs > msThreshold);''', "lagging condition"),

    # 3) 告警文案带上两个阈值
    ('''        String text = String.format(
                "【卡顿告警】TPS 低于阈值\\n当前 TPS：%.2f（阈值 %.1f）\\n平均每 tick：%.2f ms\\n样本：%d",
                stats.tps, threshold, stats.averageMs, stats.samples);
        LOGGER.warn("[告警] TPS {} 低于阈值 {}，推送告警", String.format("%.2f", stats.tps), threshold);''',
     '''        String text = String.format(
                "【卡顿告警】服务器卡顿\\n当前 TPS：%.2f（阈值 %.1f）\\n平均每 tick：%.2f ms（阈值 %.0f ms）\\n样本：%d",
                stats.tps, threshold, stats.averageMs, msThreshold, stats.samples);
        LOGGER.warn("[告警] TPS {}（阈值 {}）/ 平均 tick {}ms（阈值 {}ms），推送告警",
                String.format("%.2f", stats.tps), threshold,
                String.format("%.2f", stats.averageMs), msThreshold);''', "alert text"),

    # 4) 诊断输出同步两个阈值
    ('''        sb.append("· 卡顿告警：").append(on ? "已开启" : "已关闭")
                .append("，阈值 ").append(String.format("%.1f", thr)).append(" TPS，持续 ")
                .append(config.getInt("system.lag_alert.sustain_seconds", 10)).append(" 秒触发");''',
     '''        double msThr = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
        sb.append("· 卡顿告警：").append(on ? "已开启" : "已关闭")
                .append("，阈值 ").append(String.format("%.1f", thr)).append(" TPS")
                .append(" 或 ").append(String.format("%.0f", msThr)).append(" ms/tick，持续 ")
                .append(config.getInt("system.lag_alert.sustain_seconds", 2)).append(" 秒触发");''', "diag text"),
])

# 配置模板
edit(r"config\YamlConfig.java", [
    ('''                "    tps_threshold: 15              # TPS 低于阈值算卡顿",
                "    sustain_seconds: 10            # 持续多少秒才告警",''',
     '''                "    tps_threshold: 17              # TPS 低于此值算卡顿（20=满速）",
                "    tick_ms_threshold: 100         # 平均每 tick 超过此毫秒数也算卡顿",
                "    sustain_seconds: 2             # 持续多少秒才告警（两个条件任一满足即算卡顿）",''', "template"),
])

print("---- done ----")
