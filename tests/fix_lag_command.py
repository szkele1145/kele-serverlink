# -*- coding: utf-8 -*-
"""#告警 命令：查看/设置 TPS 阈值与 ms 阈值，写回 config.yml。

- #告警               → 查看当前配置 + 用法
- #告警 tps 17        → 设 TPS 阈值
- #告警 ms 100        → 设 ms/tick 阈值
- #告警 秒数 2        → 设持续秒数
- #告警 开启/关闭     → 原开关行为（走 SWITCHABLE）
管理员可用，写盘用 config.set + save（会备份 .bak）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 在「广播拦截」之前加 #告警 拦截
anchor = '''        // ---- 定时广播（#广播 列表 / #广播 立即 [序号]）----'''
add = '''        // ---- 卡顿告警配置（#告警 tps 17 / ms 100 / 秒数 2）----
        if ("告警".equals(sub) || "lag".equals(sub)) {
            return handleLagConfig(args, ctx);
        }

''' + anchor
if anchor in t and "handleLagConfig(args, ctx)" not in t:
    t = t.replace(anchor, add, 1)
    print("  ok: intercept")

# 方法（放在 handleSystemSwitch 前）
method_anchor = '''    private String handleSystemSwitch(String sub, String args, Context ctx) {'''
method = '''    /**
     * 卡顿告警配置命令（管理员）。
     *
     * <p>用户不需要手动编辑 config.yml 就能调阈值；改完写盘并让 Announcer 重载。
     */
    private boolean handleLagConfig(String args, Context ctx) {
        if (!ctx.isAdmin) {
            replyForLag.accept(Lang.t("k.0a218a2ed6"));
            return true;
        }
        String arg = args == null ? "" : args.trim();
        if (arg.isEmpty()) {
            double tps = config.getDouble("system.lag_alert.tps_threshold", 17.0);
            double ms = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
            int sec = config.getInt("system.lag_alert.sustain_seconds", 2);
            boolean on = config.getBoolean("system.lag_alert.enable", true);
            replyForLag.accept("【卡顿告警】" + (on ? "已开启" : "已关闭")
                    + "\\n当前：TPS < " + tps + " 或 平均 tick > " + ms + "ms，持续 " + sec + " 秒"
                    + "\\n设置：#告警 tps <数值> / ms <数值> / 秒数 <数值> / 开启 / 关闭");
            return true;
        }
        String[] parts = arg.split("\\\\s+");
        String what = parts[0].toLowerCase();
        if (what.equals("开启") || what.equals("on")) {
            config.set("system.lag_alert.enable", Boolean.TRUE);
            persistLagConfig(ctx, "已开启卡顿告警");
            return true;
        }
        if (what.equals("关闭") || what.equals("off")) {
            config.set("system.lag_alert.enable", Boolean.FALSE);
            persistLagConfig(ctx, "已关闭卡顿告警");
            return true;
        }
        if (parts.length < 2) {
            replyForLag.accept("用法：#告警 tps <数值> / ms <数值> / 秒数 <数值> / 开启 / 关闭");
            return true;
        }
        try {
            if (what.equals("tps")) {
                double v = Double.parseDouble(parts[1]);
                config.set("system.lag_alert.tps_threshold", v);
                persistLagConfig(ctx, "TPS 阈值已设为 " + v);
            } else if (what.equals("ms")) {
                double v = Double.parseDouble(parts[1]);
                config.set("system.lag_alert.tick_ms_threshold", v);
                persistLagConfig(ctx, "tick 耗时阈值已设为 " + v + "ms");
            } else if (what.equals("秒数") || what.equals("sec")) {
                int v = Integer.parseInt(parts[1]);
                config.set("system.lag_alert.sustain_seconds", v);
                persistLagConfig(ctx, "持续秒数已设为 " + v);
            } else {
                replyForLag.accept("未知项：" + what + "。可用：tps / ms / 秒数 / 开启 / 关闭");
            }
        } catch (NumberFormatException e) {
            replyForLag.accept("数值格式不对：" + parts[1]);
        }
        return true;
    }

    /** 供 handleLagConfig 使用的回复出口（在 execute 里设置）。 */
    private java.util.function.Consumer<String> replyForLag;

    /** 写盘 + 让 Announcer 重载 + 回复。 */
    private void persistLagConfig(Context ctx, String msg) {
        try {
            config.save();
        } catch (Exception e) {
            LOGGER.warn("[告警] 保存配置失败：{}", e.toString());
        }
        if (announcer != null) {
            try {
                announcer.reload();
            } catch (Exception ignored) {
            }
        }
        replyForLag.accept(msg);
    }

''' + method_anchor
if method_anchor in t and "handleLagConfig" not in t:
    t = t.replace(method_anchor, method, 1)
    print("  ok: method")

# execute 里设 replyForLag
old_exec = '''        // ---- 语言上下文 ----'''
if "replyForLag = reply;" not in t:
    t = t.replace(old_exec, '''        replyForLag = reply;
        // ---- 语言上下文 ----''', 1)
    print("  ok: reply outlet")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
