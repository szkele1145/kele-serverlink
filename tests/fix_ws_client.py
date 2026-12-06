# -*- coding: utf-8 -*-
"""修 QQOfficialWSClient：发送串行化 + 心跳失败语义 + lastCloseCode 重置。"""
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


# ---------- 1) 字段 ----------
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
     * 发送 —— 这个异常被当成「发送失败」直接把消息丢了（真机反馈「多条消息
     * 短时间一起发会丢」）。这里串行化。
     */
    private final Object sendLock = new Object();""", "fields")

# ---------- 2) sendJson 整体替换（串行化 + 超时降 5s） ----------
old_send = '''    private boolean sendJson(JsonObject payload) {
        WebSocket ws = socketHolder.get();
        if (ws == null) {
            return false;
        }
        try {
            // **必须等发送完成**：JDK 的 sendText 是异步的，失败只体现在返回的
            // future 上；不检查的话「帧没发出去」完全无感（真机验证抓到：
            // Identify/心跳在日志里 ok=true，但服务端从未收到，因此不回 READY、
            // 不 ACK 心跳，60 秒踢连接）。
            String text = payload.toString();
            java.util.concurrent.CompletableFuture<WebSocket> f = ws.sendText(text, true);
            f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            return true;
        } catch (java.util.concurrent.TimeoutException e) {
            LOGGER.warn("[QQ官方] 发送 WS 帧超时（10s 未完成），连接可能已死");
            return false;
        } catch (Exception e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            LOGGER.warn("[QQ官方] 发送 WS 帧失败: {}: {}",
                    cause.getClass().getName(), cause.getMessage());
            return false;
        }
    }'''
new_send = '''    /**
     * 发送一帧到官方网关。
     *
     * <p>两个关键点（都是真机踩出来的）：
     * <ol>
     *   <li><b>必须等发送完成</b>：JDK 的 sendText 是异步的，失败只体现在返回的
     *       future 上；不检查的话「帧没发出去」完全无感。</li>
     *   <li><b>必须串行</b>：JDK 不允许并发 sendText，业务消息与心跳同时发会抛
     *       IllegalStateException，导致消息被静默丢弃。</li>
     * </ol>
     */
    private boolean sendJson(JsonObject payload) {
        synchronized (sendLock) {
            // 锁内重新取 socket：等锁期间可能已断开或已重连
            WebSocket ws = socketHolder.get();
            if (ws == null) {
                return false;
            }
            try {
                String text = payload.toString();
                java.util.concurrent.CompletableFuture<WebSocket> f = ws.sendText(text, true);
                f.get(5, java.util.concurrent.TimeUnit.SECONDS);
                return true;
            } catch (java.util.concurrent.TimeoutException e) {
                LOGGER.warn("[QQ官方] 发送 WS 帧超时（5s 未完成），连接可能已死");
                return false;
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                LOGGER.warn("[QQ官方] 发送 WS 帧失败: {}: {}",
                        cause.getClass().getName(), cause.getMessage());
                return false;
            } catch (Exception e) {
                LOGGER.warn("[QQ官方] 发送 WS 帧异常: {}", e.toString());
                return false;
            }
        }
    }'''
rep(old_send, new_send, "sendJson serialized")

# ---------- 3) 心跳逻辑：发送失败 != 无 ACK ----------
old_hb = '''            boolean ok = sendJson(payload);
            LOGGER.info("[QQ官方] 心跳发送 seq={} ok={}", lastSeq, ok);
            if (!ok) {
                LOGGER.warn("[QQ官方] 心跳发送失败，连接可能已断开");
            }
            // 发送失败与「连上了但没 ACK」统一按失败处理，避免两者都说「链路
            // 有问题」时累积 2 次就误断连（此前就是 2 次阈值导致假掉线）。
            int miss = hbAckMiss.incrementAndGet();
            if (miss >= 2) {
                LOGGER.warn("[QQ官方] 心跳连续无 ACK，判定连接失活，重连");
                hbAckMiss.set(0);
                WebSocket ws = socketHolder.getAndSet(null);
                if (ws != null) {
                    try {
                        ws.abort();
                    } catch (Exception ignored) {
                        // 关闭失败由重连循环兜底
                    }
                }
            }'''
new_hb = '''            boolean ok = sendJson(payload);
            LOGGER.info("[QQ官方] 心跳发送 seq={} ok={}", lastSeq, ok);
            if (!ok) {
                // 发送失败单独计数：「帧没发出去」与「发了但服务端没 ACK」是两种
                // 故障，混在一起会把瞬时网络抖动放大成假掉线（真机反馈：心跳
                // 发送失败后 status 直接变未连接）。容忍 3 次。
                int sendFail = hbSendFail.incrementAndGet();
                LOGGER.warn("[QQ官方] 心跳发送失败（连续 {} 次）", sendFail);
                if (sendFail >= 3) {
                    LOGGER.warn("[QQ官方] 心跳连续发送失败，判定连接失活，重连");
                    hbSendFail.set(0);
                    abortSocket();
                }
                return;
            }
            hbSendFail.set(0);
            // 发送成功才统计「有没有收到 ACK」；连续 3 次没 ACK 才重连
            int miss = hbAckMiss.incrementAndGet();
            if (miss >= 3) {
                LOGGER.warn("[QQ官方] 心跳连续 {} 次无 ACK，判定连接失活，重连", miss);
                hbAckMiss.set(0);
                abortSocket();
            }'''
rep(old_hb, new_hb, "heartbeat semantics")

# ---------- 4) 抽 abortSocket + runForever 重置 lastCloseCode ----------
rep('''    private void scheduleReconnect() {''',
    '''    /** 主动断开当前连接（不置 stopping），由重连循环接管。 */
    private void abortSocket() {
        WebSocket ws = socketHolder.getAndSet(null);
        connected.set(false);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 关闭失败由重连循环兜底
            }
        }
    }

    private void scheduleReconnect() {''', "abortSocket helper")

rep('''    void runForever() {
        int backoff = 3;
        while (!stopping.get()) {
            if (lastCloseCode.get() == 4014) {
                // 服务端拒绝接入（需开通权限），放宽退避避免无意义重试
                LOGGER.info("[QQ官方] 60s 后重试（等待开通权限/修改配置）");
                sleep(60_000);
                continue;
            }''',
    '''    void runForever() {
        int backoff = 3;
        while (!stopping.get()) {
            // **取出上次的关闭码并清零**：它只对「上一次尝试」有意义。
            // 不重置的后果：某次因 4014（连接频率超限）断开后，即使后续已恢复，
            // 也会永远停在退避分支里不再真正连接（真机反馈「断连后重连还连不上」）。
            int prevClose = lastCloseCode.getAndSet(0);
            if (prevClose == 4014) {
                LOGGER.info("[QQ官方] {}s 后重试（连接频率受限/等待开通权限）", backoff);
                sleep(backoff * 1000L);
                backoff = Math.min(backoff * 2, 300);
                continue;
            }''', "runForever reset close code")

# ---------- 5) 4014 分支退避改为递增 ----------
rep('''                LOGGER.info("[QQ官方] 60s 后重试（等待开通权限/修改配置）");
                sleep(60_000);
                continue;''',
    '''                LOGGER.info("[QQ官方] {}s 后重试（连接频率受限/等待开通权限）", backoff);
                sleep(backoff * 1000L);
                backoff = Math.min(backoff * 2, 300);
                continue;''', "4014 backoff")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
