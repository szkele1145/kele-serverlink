# -*- coding: utf-8 -*-
"""TPS 诊断：Announcer 暴露 status()，CommandSystem #状态 显示。"""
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


# ---------- 1) Announcer：加 lagStatus() ----------
edit(r"system\Announcer.java", [
    ('''    /**
     * 把条目的触发条件说成人话（给 #广播 列表 用）。 */''',
     '''    /**
     * 卡顿告警的诊断信息（给 {@code #状态} 用）。
     *
     * <p>用户反馈「TPS 警告不生效」时，用这一段就能区分：
     * 「告警没开」/「TPS 没真掉下去」/「目标群没配」。
     */
    public String lagStatus() {
        StringBuilder sb = new StringBuilder();
        boolean hasKey = config.contains("system.lag_alert.enable");
        boolean on = !hasKey || config.getBoolean("system.lag_alert.enable", true);
        double thr = config.getDouble("system.lag_alert.tps_threshold", 15.0);
        sb.append("· 卡顿告警：").append(on ? "已开启" : "已关闭")
                .append("，阈值 ").append(String.format("%.1f", thr)).append(" TPS，持续 ")
                .append(config.getInt("system.lag_alert.sustain_seconds", 10)).append(" 秒触发");
        if (!hasKey) {
            sb.append("（配置未写 enable，默认开启）");
        }
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            ServerQuery.TickStats ts = ServerQuery.tickStats(server);
            sb.append("\\n· 当前 TPS：")
                    .append(ts.samples > 0 ? String.format("%.2f", ts.tps) : "无数据")
                    .append("（平均 ").append(String.format("%.2f", ts.averageMs)).append(" ms/tick）");
        }
        java.util.List<String> groups = targetGroups("system.lag_alert.groups");
        sb.append("\\n· 告警目标群：")
                .append(groups.isEmpty() ? "（未配置）" : String.join(", ", groups));
        return sb.toString();
    }

    /**
     * 把条目的触发条件说成人话（给 #广播 列表 用）。 */''', "lagStatus"),
])

# ---------- 2) CommandSystem：#状态 拼接 announcer.lagStatus() ----------
edit(r"command\CommandSystem.java", [
    ('''        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());''',
     '''        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());
        // TPS / 卡顿告警诊断：用户反馈「TPS 警告不生效」时靠这一段定位
        if (announcer != null) {
            try {
                sb.append("\\n").append(announcer.lagStatus());
            } catch (Exception ignored) {
                // 诊断失败不影响状态输出
            }
        }''', "status lag"),
])

print("---- done ----")
