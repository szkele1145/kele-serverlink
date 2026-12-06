# -*- coding: utf-8 -*-
"""describe 显示条件 + 配置模板示例。"""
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
    # describe 用条件描述
    ('''            sb.append(i + 1).append(". 每 ").append(it.intervalSeconds).append(" 秒")
                    .append("（约 ").append(remain).append(" 秒后） ")
                    .append(text).append('\\n');''',
     '''            sb.append(i + 1).append(". ").append(condDesc(it))
                    .append("（约 ").append(remain).append(" 秒后） ")
                    .append(text).append('\\n');''', "describe uses condDesc"),

    # 新增 condDesc
    ('''    /** 列出当前配置的定时消息（给 {@code #广播 列表} 用）。 */''',
     '''    /** 把条目的触发条件说成人话（给 #广播 列表 用）。 */
    static String condDesc(Item it) {
        if (it.at != null) {
            return "一次性 " + it.at.toString().replace('T', ' ')
                    + (it.sent ? "（已发）" : "（待发）");
        }
        StringBuilder sb = new StringBuilder();
        if (it.weekdays.isEmpty()) {
            sb.append("每 ").append(it.intervalSeconds).append(" 秒");
        } else {
            java.util.List<String> names = new java.util.ArrayList<>();
            String[] wd = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
            for (int d = 1; d <= 7; d++) {
                if (it.weekdays.contains(d)) {
                    names.add(wd[d]);
                }
            }
            sb.append(String.join("/", names)).append(" 每 ")
                    .append(it.intervalSeconds).append(" 秒");
        }
        if (it.timeFrom != null && it.timeTo != null) {
            sb.append("，仅在 ").append(it.timeFrom).append("-").append(it.timeTo);
        }
        return sb.toString();
    }

    /** 列出当前配置的定时消息（给 {@code #广播 列表} 用）。 */''', "condDesc"),
])

# 配置模板：announce.items 示例补条件
edit(r"config\YamlConfig.java", [
    ('''                "    items:                         # 每条：间隔秒数 + 内容（{online}/{max} 会替换）",
                "      # - interval: 1800",
                "      #   message: \\"服务器在线 {online}/{max} 人，欢迎加入！\\"",''',
     '''                "    items:                         # 每条：间隔秒数 + 内容（{online}/{max} 会替换）",
                "      # 常规：每 30 分钟一次",
                "      # - interval: 1800",
                "      #   message: \\"服务器在线 {online}/{max} 人，欢迎加入！\\"",
                "      # 只在周末：星期里任选（sat/sun 或 周六/周日 或 6/7）",
                "      # - interval: 3600",
                "      #   message: \\"周末活动开启，双倍经验！\\"",
                "      #   weekdays: [sat, sun]",
                "      # 只在每天 20:00-22:00 之间（可跨午夜，如 22:00-02:00）",
                "      # - interval: 600",
                "      #   message: \\"夜间时段，注意休息~\\"",
                "      #   time_from: \\"20:00\\"",
                "      #   time_to: \\"22:00\\"",
                "      # 一次性：到点只发一次（写成过去的时间则不会再发）",
                "      # - message: \\"新年快乐！\\"",
                "      #   at: \\"2027-01-01 00:00\\"",
                "      # 组合：只在周末的 21:00-23:00 发",
                "      # - interval: 900",
                "      #   message: \\"周末夜间活动进行中\\"",
                "      #   weekdays: [sat, sun]",
                "      #   time_from: \\"21:00\\"",
                "      #   time_to: \\"23:00\\"",''', "config examples"),
])

print("---- done ----")
