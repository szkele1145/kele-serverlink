# -*- coding: utf-8 -*-
"""#状态 显示 TPS 与告警门槛；Announcer 启动打印告警配置。"""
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


# ---------- 1) CommandSystem：#状态 加 TPS 诊断 ----------
edit(r"command\CommandSystem.java", [
    ('''        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());''',
     '''        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());
        // TPS / 卡顿告警诊断：用户反馈「TPS 警告不生效」时，用这一行
        // 就能看出是「告警没开」还是「TPS 没真的掉下去」
        try {
            net.minecraft.server.MinecraftServer srv = serverSupplier == null
                    ? null : serverSupplier.get();
            if (srv != null) {
                com.kele.serverlink.mc.ServerQuery.TickStats ts =
                        com.kele.serverlink.mc.ServerQuery.tickStats(srv);
                boolean hasKey = config.contains("system.lag_alert.enable");
                boolean lagOn = !hasKey
                        || config.getBoolean("system.lag_alert.enable", true);
                double thr = config.getDouble("system.lag_alert.tps_threshold", 15.0);
                sb.append("\\n· 当前 TPS：")
                        .append(ts.samples > 0 ? String.format("%.2f", ts.tps) : "无数据")
                        .append("（平均 ").append(String.format("%.2f", ts.averageMs))
                        .append(" ms/tick）");
                sb.append("\\n· 卡顿告警：")
                        .append(lagOn ? "已开启" : "已关闭")
                        .append("，阈值 ").append(String.format("%.1f", thr))
                        .append(" TPS，持续 ")
                        .append(config.getInt("system.lag_alert.sustain_seconds", 10))
                        .append(" 秒触发")
                        .append(hasKey ? "" : "（配置未写 enable，默认开启）");
            }
        } catch (Exception ignored) {
            // TPS 诊断失败不影响状态输出
        }''', "status tps"),
])

print("---- done ----")
