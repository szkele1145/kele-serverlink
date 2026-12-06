# -*- coding: utf-8 -*-
"""在线时长：定期落盘 + 关服兜底结算（防崩溃丢时长）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段
rep("""    private final java.util.Map<String, Long> loginTimes""",
    """    /** 上次结算在线时长的时间（毫秒），用于定期落盘。 */
    private long lastOnlineFlushAt;

    private final java.util.Map<String, Long> loginTimes""", "flush field")

# 2) flushOnlineTime 方法（放在 onServerStopping 之前）
rep("""    private void onServerStopping(ServerStoppingEvent event) {""",
    """    /**
     * 把「当前在线玩家」的时长结算到 stats，并把起点重置为现在。
     *
     * <p><b>为什么需要</b>：在线时长原来只在 {@code PlayerLoggedOutEvent}
     * 里结算。服务器**崩溃 / 被强杀**时玩家不会触发 logout，`loginTimes`
     * 里的整段时长就随进程消失（用户反馈「重启时还有玩家在线，这次时长
     * 不计入」）。
     *
     * <p>定期结算把损失限制在结算间隔内（当前 1 分钟），而不是整段会话。
     */
    private void flushOnlineTime() {
        long now = System.currentTimeMillis();
        lastOnlineFlushAt = now;
        if (playerStats == null || loginTimes.isEmpty()) {
            return;
        }
        for (java.util.Map.Entry<String, Long> e : loginTimes.entrySet()) {
            Long start = e.getValue();
            if (start == null) {
                continue;
            }
            long elapsedMs = now - start;
            if (elapsedMs < 1000L) {
                continue;
            }
            try {
                playerStats.addOnlineSeconds(e.getKey(), elapsedMs / 1000L);
                // 重置起点：下次只结算增量，不会重复累加
                e.setValue(now);
            } catch (Exception ex) {
                LOGGER.debug("[统计] 结算 {} 在线时长失败: {}", e.getKey(), ex.toString());
            }
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {""", "flush method")

# 3) 关服兜底结算（在 stopVoteScheduler 之前）
rep("""        stopVoteScheduler();
        stopConnector();
        ChatInjector.setServer(null);""",
    """        // 关服兜底：把还在线的玩家时长结算掉（正常 /stop 会先踢人，
        // 但崩溃边缘或某些 mod 场景可能没触发 logout）
        try {
            flushOnlineTime();
        } catch (Exception e) {
            LOGGER.warn("[统计] 关服结算在线时长失败: {}", e.toString());
        }
        stopVoteScheduler();
        stopConnector();
        ChatInjector.setServer(null);""", "stopping flush")

# 4) 每秒调度里定期结算（announcer.tick 之后）
rep("""                if (announcer != null) {
                    announcer.tick();
                }""",
    """                if (announcer != null) {
                    announcer.tick();
                }
                // 每 60 秒把在线玩家的时长落盘（防崩溃丢整段）
                if (System.currentTimeMillis() - lastOnlineFlushAt >= 60_000L) {
                    flushOnlineTime();
                }""", "periodic flush")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
