# -*- coding: utf-8 -*-
"""WS 重连卡死：connectOnce 的 await 加超时 + 重连请求标志。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\ws\QQOfficialWSClient.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段：重连请求标志
rep("""    private final AtomicReferenceHolder socketHolder = new AtomicReferenceHolder();""",
    """    private final AtomicReferenceHolder socketHolder = new AtomicReferenceHolder();

    /**
     * 「请尽快重连」标志。
     *
     * <p>为什么不能只靠 {@code ws.abort()}：JDK 的 WebSocket 在 abort 时
     * **不保证**回调 onClose/onError。connectOnce 里的 {@code closed.await()}
     * 就永远等不到 countDown —— 外层 runForever 的重连循环也跟着永远卡住。
     * 真机表现：op:7 之后 4 小时一直发心跳失败、一次都没重连。
     *
     * <p>现在 connectOnce 用带超时的 await 轮询这个标志，超时就自己 abort
     * 并返回，让 runForever 走下一轮。
     */
    private final java.util.concurrent.atomic.AtomicBoolean reconnectRequested =
            new java.util.concurrent.atomic.AtomicBoolean(false);""", "reconnect flag")

# 2) scheduleReconnect 设标志
rep("""    private void scheduleReconnect() {
        WebSocket ws = socketHolder.getAndSet(null);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }""",
    """    private void scheduleReconnect() {
        // 先置标志：即使 abort 后回调不触发，connectOnce 的轮询也会退出
        reconnectRequested.set(true);
        WebSocket ws = socketHolder.getAndSet(null);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }""", "scheduleReconnect sets flag")

# 3) connectOnce：带超时的 await 轮询
rep("""        socketHolder.set(ws);
        closed.await();
    }""",
    """        socketHolder.set(ws);
        // **不能无超时死等**：JDK WebSocket 的 abort() 不保证触发
        // onClose/onError（真机：op:7 后 4 小时卡在这里，一次都没重连）。
        // 改为「每 15 秒醒一次」，检查停止/重连请求，必要时自己 abort 并返回。
        while (true) {
            try {
                if (closed.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                    return;   // 正常关闭
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                ws.abort();
                return;
            }
            if (stopping.get()) {
                LOGGER.info("[QQ官方] 等待期间收到停止请求，关闭连接");
                try {
                    ws.abort();
                } catch (Exception ignored) {
                }
                return;
            }
            if (reconnectRequested.getAndSet(false)) {
                LOGGER.info("[QQ官方] 收到重连请求，主动结束本次连接");
                try {
                    ws.abort();
                } catch (Exception ignored) {
                }
                return;
            }
        }
    }

""", "connectOnce timeout loop")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
