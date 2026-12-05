# -*- coding: utf-8 -*-
"""内存加固：3 个无界增长点。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = BASE + "\\" + path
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


# ---------- 1) 事件执行器改有界队列（防止消息洪峰把内存吃光） ----------
edit(r"onebot\OneBotClient.java", [
    ('''    private volatile java.util.concurrent.ExecutorService eventExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-OneBot-Events");
                t.setDaemon(true);
                return t;
            });''',
     '''    /**
     * 事件处理执行器（单线程、**有界队列**）。
     *
     * <p>为什么有界：单线程 + 无界队列时，如果处理速度长期低于消息到达速度
     * （例如每条命令都要等 15s 的 callAction 超时），任务会无限堆积把堆吃满。
     * 队列满时直接拒绝并记告警 —— 丢新消息总比 OOM 强。
     */
    private volatile java.util.concurrent.ExecutorService eventExecutor =
            new java.util.concurrent.ThreadPoolExecutor(
                    1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(4096),
                    r -> {
                        Thread t = new Thread(r, "KeleServerLink-OneBot-Events");
                        t.setDaemon(true);
                        return t;
                    },
                    new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());''', "bounded queue"),
])

# ---------- 2) pendingActions 超时后清理 ----------
edit(r"onebot\OneBotClient.java", [
    ('''        WebSocket ws = socket;
        if (ws == null) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 未连接");
        }''',
     '''        WebSocket ws = socket;
        if (ws == null) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 未连接");
        }''', "ws null cleanup (no-op check)"),
])

# 在 callAction 的 future.get 处包一层清理（找实际调用点）
p = BASE + r"\onebot\OneBotClient.java"
t = io.open(p, encoding="utf-8").read()
old = "        return future.get(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);"
if old not in t:
    old = "        return future.get(timeoutSeconds, TimeUnit.SECONDS);"
if old in t:
    indent = "        "
    new = (
        "        try {\n"
        "            return future.get(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);\n"
        "        } catch (java.util.concurrent.TimeoutException e) {\n"
        "            // 超时必须把 pending 项删掉：旧实现只抛出，entry 永久残留，\n"
        "            // 网络差/服务端不响应时会一路累积（内存泄漏点）\n"
        "            pendingActions.remove(echo);\n"
        "            throw e;\n"
        "        }"
    )
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: pendingActions timeout cleanup")
else:
    print("  !! MISS: future.get anchor")

# ---------- 3) boundNoticeAt 定期清理 ----------
edit(r"KeleServerLinkMod.java", [
    ('''    /** 绑定提醒的限频记录（userId → 上次提示时间）。 */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();''',
     '''    /**
     * 绑定提醒的限频记录（userId → 上次提示时间）。
     *
     * <p>只在冷却期内有意义（10 分钟）。旧实现只写不删 —— 活跃群里每个人
     * 都留一条，长期运行会缓慢增长。超过阈值时清理过期项。
     */
    private final java.util.Map<String, Long> boundNoticeAt =
            new java.util.concurrent.ConcurrentHashMap<>();''', "doc"),
])

# 在写入处加清理
p = BASE + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
old = '''            if (last == null || now - last > cooldownMs) {
                boundNoticeAt.put(userId, now);'''
new = '''            if (last == null || now - last > cooldownMs) {
                // 超过 2048 条时清掉过期项（只是限频记录，清掉最多多发一次提示）
                if (boundNoticeAt.size() > 2048) {
                    boundNoticeAt.entrySet().removeIf(e -> now - e.getValue() > cooldownMs);
                }
                boundNoticeAt.put(userId, now);'''
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: boundNoticeAt cleanup")
else:
    print("  !! MISS: boundNoticeAt put anchor")
