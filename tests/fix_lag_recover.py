# -*- coding: utf-8 -*-
"""卡顿告警：加「恢复后补发」+ 记录持续时长/最低 TPS。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 新字段
rep('''    /** 是否已经在告警中（用于恢复时只提示一次）。 */
    private boolean alerting;''',
    '''    /** 是否已经在告警中（用于恢复时只提示一次）。 */
    private boolean alerting;
    /** 本次卡顿开始时间（毫秒）；0 表示当前没在卡。 */
    private long lagStartedAt;
    /** 本次卡顿期间的最低 TPS。 */
    private double lagMinTps = 20.0;''', "fields")

# 2) 恢复分支：补发一条总结
rep('''        if (!lagging) {
            // 恢复：清空累计，避免下次误报
            if (alerting) {
                LOGGER.info("[告警] TPS 已恢复：{}", String.format("%.2f", stats.tps));
            }
            lagAccumulated = 0;
            alerting = false;
            return;
        }''',
    '''        if (!lagging) {
            if (alerting) {
                long lastedSec = lagStartedAt > 0
                        ? (System.currentTimeMillis() - lagStartedAt) / 1000 : 0;
                double minTps = lagMinTps;
                LOGGER.info("[告警] TPS 已恢复：{}（持续约 {}s，最低 {}）",
                        String.format("%.2f", stats.tps), lastedSec,
                        String.format("%.2f", minTps));
                // **恢复后补发**：卡顿最严重时可能连本模组的告警线程也跑不动
                // （GC/CPU 打满），那一刻发不出 QQ 告警是物理限制。恢复后补一条
                // 总结，用户至少知道「刚才卡了多久、最低到多少」。
                if (lastedSec >= 5
                        && config.getBoolean("system.lag_alert.recover_notice", true)) {
                    String txt = String.format(
                            "服务器卡顿已恢复\\n持续约 %d 秒\\n最低 TPS：%.2f\\n当前 TPS：%.2f",
                            lastedSec, minTps, stats.tps);
                    for (String groupId : targetGroups("system.lag_alert.groups")) {
                        try {
                            sender.accept(groupId, txt);
                        } catch (Exception e) {
                            LOGGER.warn("[告警] 恢复通知发送到群 {} 失败: {}",
                                    groupId, e.toString());
                        }
                    }
                }
            }
            lagAccumulated = 0;
            alerting = false;
            lagStartedAt = 0;
            lagMinTps = 20.0;
            return;
        }''', "recover notice")

# 3) 卡顿分支：记录起点与最低 TPS
rep('''        lagAccumulated += 1.0;
        if (lagAccumulated < needSeconds) {
            return;
        }''',
    '''        if (lagStartedAt == 0) {
            lagStartedAt = System.currentTimeMillis();
        }
        if (stats.tps < lagMinTps) {
            lagMinTps = stats.tps;
        }
        lagAccumulated += 1.0;
        if (lagAccumulated < needSeconds) {
            return;
        }''', "track start/min")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
