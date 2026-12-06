# -*- coding: utf-8 -*-
"""把出站发送统计接到 #状态。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
CS = R + r"\src\main\java\com\kele\serverlink\command\CommandSystem.java"
MOD = R + r"\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

# ---- CommandSystem：setter + status 显示 ----
t = io.open(CS, encoding="utf-8").read()
o = t

if "setSendStats" not in t:
    t = t.replace("""    /** 设置群名存储。 */""",
                  """    /** 出站发送统计（成功数 / 失败数），由主类注入。 */
    private java.util.function.LongSupplier sentOkSupplier;
    private java.util.function.LongSupplier sentFailSupplier;

    /** 注入出站发送统计（供 #状态 展示，排查丢消息）。 */
    public void setSendStats(java.util.function.LongSupplier ok,
                             java.util.function.LongSupplier fail) {
        this.sentOkSupplier = ok;
        this.sentFailSupplier = fail;
    }

    /** 设置群名存储。 */""", 1)
    print("ok: setter")

old_status = """        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());"""
new_status = """        sb.append("\\n· 绑定玩家数：").append(boundSystem.size());
        if (sentOkSupplier != null) {
            long okCount = sentOkSupplier.getAsLong();
            long failCount = sentFailSupplier == null ? 0 : sentFailSupplier.getAsLong();
            sb.append("\\n· 出站发送：成功 ").append(okCount)
                    .append(" / 失败 ").append(failCount);
            if (failCount > 0) {
                sb.append("（失败详情见日志 [发送] 行）");
            }
        }"""
if old_status in t:
    t = t.replace(old_status, new_status, 1)
    print("ok: status display")
else:
    print("!! MISS: status anchor")

if t != o:
    io.open(CS, "w", encoding="utf-8", newline="\n").write(t)

# ---- 主类：注入 ----
t2 = io.open(MOD, encoding="utf-8").read()
o2 = t2
if "setSendStats" not in t2:
    t2 = t2.replace("        commandSystem.setGroupNames(groupNames);",
                    "        commandSystem.setGroupNames(groupNames);\n"
                    "        commandSystem.setSendStats(sentOk::get, sentFail::get);", 1)
    print("ok: main wiring")
else:
    print("  (already wired)")

if t2 != o2:
    io.open(MOD, "w", encoding="utf-8", newline="\n").write(t2)
