# -*- coding: utf-8 -*-
"""修 QQOfficialWSClient 三个真 bug：
1) sendJson 并发丢消息（JDK sendText 不允许并发）
2) 心跳发送失败被当成「无 ACK」导致误重连
3) lastCloseCode 不重置导致 4014 后永久跳过连接
"""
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


# ---------- 1) 字段：发送锁 + 心跳发送失败计数 ----------
rep("""    private final AtomicInteger hbAckMiss = new AtomicInteger(0);""",
    """    private final AtomicInteger hbAckMiss = new AtomicInteger(0);
    /** 心跳**发送**连续失败次数（与「发了但没 ACK」分开统计）。 */
    private final AtomicInteger hbSendFail = new AtomicInteger(0);
    /**
     * 帧发送锁。
     *
     * <p>JDK {@code WebSocket.sendText} <b>不允许并发</b>：上一个 send 未完成时
     * 再调会抛 {@code IllegalStateException("Previous send operation has not
     * completed")}。业务消息（dispatch 线程）与心跳（heartbeat 线程）会同时
     * 发送 —— 抛出的异常被当成「发送失败」直接丢消息（真机反馈「多条消息
     * 短时间一起发会丢」）。这里串行化。
     */
    private final Object sendLock = new Object();""", "fields")

# ---------- 2) sendJson 串行化 ----------
rep("""    private boolean sendJson(JsonObject payload) {
        WebSocket ws = socketHolder.get();
        if (ws == null) {
            return false;
        }
        try {""",
    """    private boolean sendJson(JsonObject payload) {
        // 串行化：并发 sendText 会抛 IllegalStateException（见 sendLock 注释）。
        // 锁内重新取 socket —— 等锁期间可能已断开/重连。
        synchronized (sendLock) {
            WebSocket ws = socketHolder.get();
            if (ws == null) {
                return false;
            }
            try {""", "sendJson lock head")

rep("""            String text = payload.toString();
            java.util.concurrent.CompletableFuture<WebSocket> f = ws.sendText(text, true);
            f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            return true;""",
    """                String text = payload.toString();
                java.util.concurrent.CompletableFuture<WebSocket> f = ws.sendText(text, true);
                f.get(5, java.util.concurrent.TimeUnit.SECONDS);
                return true;""", "sendJson send")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("阶段 1 完成（需要手工核对缩进）")
