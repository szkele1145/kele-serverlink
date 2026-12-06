# -*- coding: utf-8 -*-
"""多线程分区发送 + 发送统计 + 升 1.0.10。"""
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


# 1) 单线程 ioExecutor -> 按群分区的多线程
rep("""    private final java.util.concurrent.ExecutorService ioExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-IO");
                t.setDaemon(true);
                return t;
            });""",
    """    /**
     * 出站分区执行器：**同一个群的消息串行，不同群并行**。
     *
     * <p>为什么不能简单开多线程：官方要求同一 {@code msg_id} 的
     * {@code msg_seq} 递增不重复，并发发同一个群会撞 seq、也会让消息乱序。
     * 所以按 {@code groupId} 哈希固定分区到 N 个**单线程**执行器：
     * <ul>
     *   <li>同群 → 落到同一个执行器 → 天然串行，seq 与顺序都安全；</li>
     *   <li>跨群 → 分布在不同执行器 → 并行提升吞吐；</li>
     *   <li>每个执行器内部串行，也顺带避免了打爆官方频率限制。</li>
     * </ul>
     */
    private final java.util.concurrent.ExecutorService[] ioExecutors =
            createIoExecutors(4);

    private static java.util.concurrent.ExecutorService[] createIoExecutors(int n) {
        java.util.concurrent.ExecutorService[] arr =
                new java.util.concurrent.ExecutorService[n];
        for (int i = 0; i < n; i++) {
            final int idx = i;
            arr[i] = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-IO-" + idx);
                t.setDaemon(true);
                return t;
            });
        }
        return arr;
    }

    /** 按群号选择执行器（同群必然同区）。 */
    private java.util.concurrent.ExecutorService ioFor(String groupId) {
        int idx = Math.floorMod(groupId == null ? 0 : groupId.hashCode(),
                ioExecutors.length);
        return ioExecutors[idx];
    }

    /** 出站发送计数（排查丢消息用）。 */
    private final java.util.concurrent.atomic.AtomicLong sentOk =
            new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong sentFail =
            new java.util.concurrent.atomic.AtomicLong();""", "partitioned executors")

# 2) onServerChat 改为按群分区
rep("""        // 异步发送：绝不在主线程做 HTTP（见 ioExecutor 注释）
        final String finalMessage = message;
        ioExecutor.execute(() -> {
            for (String groupId : forwardGroupIds()) {
                try {
                    sendToGroup(groupId, finalMessage);
                } catch (Exception e) {
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }
            }
        });""",
    """        // 异步发送：绝不在主线程做 HTTP；按群分区并行（同群串行）
        final String finalMessage = message;
        for (String groupId : forwardGroupIds()) {
            ioFor(groupId).execute(() -> {
                try {
                    sendToGroup(groupId, finalMessage);
                    sentOk.incrementAndGet();
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }
            });
        }""", "chat send partitioned")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")

# 3) #状态 里显示发送统计
p2 = R + r"\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t2 = io.open(p2, encoding="utf-8").read()
if "出站队列" not in t2:
    print("  (状态统计需要在主类暴露，跳过)")

# 4) 升 1.0.10
EDITS = [
    (r"\build.gradle", "version = '1.0.9'", "version = '1.0.10'"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml",
     'version = "1.0.9"', 'version = "1.0.10"'),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java",
     'VERSION = "1.0.9"', 'VERSION = "1.0.10"'),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     'CURRENT_VERSION = "1.0.9"', 'CURRENT_VERSION = "1.0.10"'),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
