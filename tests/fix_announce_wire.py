# -*- coding: utf-8 -*-
"""CommandSystem：接入 #广播 列表 / #广播 立即。"""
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


edit(r"command\CommandSystem.java", [
    # 1) 字段 + setter
    ('''    /** 群显示名（group_names.json）。 */''',
     '''    /** 定时广播 / 卡顿告警（Announcer）。 */
    private com.kele.serverlink.system.Announcer announcer;

    /** 注入 Announcer（供 #广播 列表 / 立即 使用）。 */
    public void setAnnouncer(com.kele.serverlink.system.Announcer a) {
        this.announcer = a;
    }

    /** 群显示名（group_names.json）。 */''', "field + setter"),

    # 2) 在开关逻辑之前拦截
    ('''        // ---- 系统开关命令（原版每个系统都支持「<系统名> 开启/关闭」）----
        String switchReply = handleSystemSwitch(sub, args, ctx);''',
     '''        // ---- 定时广播（#广播 列表 / #广播 立即 [序号]）----
        // 必须在 handleSystemSwitch 之前拦截，否则「列表/立即」会被当成
        // 非法的开启/关闭参数。
        if ("广播".equals(sub) || "定时消息".equals(sub)) {
            String arg = args == null ? "" : args.trim();
            if (arg.isEmpty() || arg.equals("列表") || arg.equals("list")
                    || arg.equals("查看")) {
                reply.accept(announcer == null ? "广播系统未初始化。"
                        : announcer.describe());
                return true;
            }
            if (arg.startsWith("立即") || arg.startsWith("send")
                    || arg.startsWith("现在")) {
                if (!ctx.isAdmin) {
                    reply.accept("只有管理员能手动触发广播。");
                    return true;
                }
                String num = arg.replaceAll("\\\\D+", "");
                int idx = 1;
                if (!num.isEmpty()) {
                    try {
                        idx = Integer.parseInt(num);
                    } catch (NumberFormatException ignored) {
                        idx = 1;
                    }
                }
                reply.accept(announcer == null ? "广播系统未初始化。"
                        : announcer.triggerNow(idx));
                return true;
            }
            // 其它参数（开启/关闭）交给下面的开关逻辑
        }

        // ---- 系统开关命令（原版每个系统都支持「<系统名> 开启/关闭」）----
        String switchReply = handleSystemSwitch(sub, args, ctx);''', "command intercept"),

    # 3) 帮助补一行
    ('''                p + "关键词 开启|关闭         运行时开关（违禁词/待办/投票/绑定/广播/告警同）",''',
     '''                p + "广播 列表|立即 [序号]    查看定时消息 / 立即发一条",
                p + "关键词 开启|关闭         运行时开关（违禁词/待办/投票/绑定/广播/告警同）",''', "help line"),
])

# 4) 主类注入 announcer
p = R + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
old = "        commandSystem.setSendStats(sentOk::get, sentFail::get);"
new = ("        commandSystem.setSendStats(sentOk::get, sentFail::get);\n"
       "        commandSystem.setAnnouncer(announcer);")
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: main wiring")
else:
    print("  !! MISS: main wiring")

print("---- done ----")
