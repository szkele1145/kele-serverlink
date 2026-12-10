# -*- coding: utf-8 -*-
"""#告警 命令：#告警 阈值 <tps> <mspt>（管理员，写盘 + 重载）。

例如：#告警 阈值 17 100
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) execute 拦截（放在广播拦截前）
anchor = '''        // ---- 定时广播（#广播 列表 / #广播 立即 [序号]）----'''
if anchor in t and '"告警".equals(sub)' not in t:
    t = t.replace(anchor, '''        // ---- 卡顿告警阈值（#告警 阈值 <tps> <mspt>）----
        if ("告警".equals(sub) || "lag".equals(sub)) {
            if (!ctx.isAdmin) {
                reply.accept(Lang.t("k.0a218a2ed6"));
                return true;
            }
            String a = args == null ? "" : args.trim();
            if (a.isEmpty() || a.equals("列表") || a.equals("查看")) {
                double curTps = config.getDouble("system.lag_alert.tps_threshold", 17.0);
                double curMs = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
                boolean on = config.getBoolean("system.lag_alert.enable", true);
                reply.accept("【卡顿告警】" + (on ? "已开启" : "已关闭")
                        + "\\n当前：TPS < " + curTps + " 或 平均 tick > " + curMs + "ms"
                        + "\\n设置：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");
                return true;
            }
            String[] pp = a.split("\\\\s+");
            if (pp.length >= 3 && pp[0].equals("阈值")) {
                try {
                    double tps = Double.parseDouble(pp[1]);
                    double ms = Double.parseDouble(pp[2]);
                    config.set("system.lag_alert.tps_threshold", tps);
                    config.set("system.lag_alert.tick_ms_threshold", ms);
                    try {
                        config.save();
                    } catch (Exception se) {
                        LOGGER.warn("[告警] 保存配置失败：{}", se.toString());
                    }
                    if (announcer != null) {
                        try {
                            announcer.reload();
                        } catch (Exception ignored) {
                        }
                    }
                    reply.accept("卡顿告警阈值已设为：TPS < " + tps
                            + " 或 平均 tick > " + ms + "ms");
                } catch (NumberFormatException ne) {
                    reply.accept("数值格式不对。用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");
                }
            } else {
                reply.accept("用法：#告警 阈值 <tps> <mspt>，例：#告警 阈值 17 100");
            }
            return true;
        }

''' + anchor, 1)
    print("  ok: intercept")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
