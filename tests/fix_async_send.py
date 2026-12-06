# -*- coding: utf-8 -*-
"""MC→QQ 发送异步化（不阻塞主线程）+ 升 1.0.9。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
P = R + r"\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) IO 线程池字段
rep("""    /** 群显示名（group_names.json，由 #设置群名 维护）。""",
    """    /**
     * 出站 IO 线程池（MC→QQ 的 HTTP 发送）。
     *
     * <p><b>为什么必须异步</b>：{@code ServerChatEvent} 在**主线程**触发，而
     * 往 QQ 发消息是 HTTP 请求（几百毫秒到几秒）。同步发会让主线程被网络 IO
     * 卡住 —— 表现为 TPS 下跌、注入到游戏的 QQ 消息积压（用户感知为「双向都
     * 丢消息」），严重时触发看门狗重启。
     */
    private final java.util.concurrent.ExecutorService ioExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-IO");
                t.setDaemon(true);
                return t;
            });

    /** 群显示名（group_names.json，由 #设置群名 维护）。""", "io field")

# 2) onServerChat 异步发送
rep("""        for (String groupId : forwardGroupIds()) {
            sendToGroup(groupId, message);
        }
    }""",
    """        // 异步发送：绝不在主线程做 HTTP（见 ioExecutor 注释）
        final String finalMessage = message;
        ioExecutor.execute(() -> {
            for (String groupId : forwardGroupIds()) {
                try {
                    sendToGroup(groupId, finalMessage);
                } catch (Exception e) {
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }
            }
        });
    }""", "async chat send")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")

# 3) 升 1.0.9
EDITS = [
    (r"\build.gradle", "version = '1.0.8'", "version = '1.0.9'"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml",
     'version = "1.0.8"', 'version = "1.0.9"'),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java",
     'VERSION = "1.0.8"', 'VERSION = "1.0.9"'),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     'CURRENT_VERSION = "1.0.8"', 'CURRENT_VERSION = "1.0.9"'),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
