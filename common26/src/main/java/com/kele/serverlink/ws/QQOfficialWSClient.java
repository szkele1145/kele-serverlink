package com.kele.serverlink.ws;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kele.serverlink.ws.protocol.QQProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * QQ 官方开放平台 WebSocket 客户端（ws 模式）。
 *
 * <p>基于 JDK 自带的 {@link java.net.http.WebSocket}（<b>只连出去，不监听
 * 任何端口</b>）；实现 op 状态机 + 心跳调度 + 指数退避重连。
 *
 * <p>关键不变量（与 Python 侧实现一一对应）：
 * <ul>
 *   <li>{@code lastSeq} 收到即记（心跳包 d 要的是「收到的最新 s」）；</li>
 *   <li>{@code ackedSeq} 只在事件<b>处理成功</b>后推进 —— Resume 用它，
 *       否则处理失败的事件会被永久跳过；</li>
 *   <li>关闭码 4006/4007/4008/4009 与 4900-4913 必须清空会话位点；
 *       4914/4915 停止重连；4010-4013 停止重连；4014 长退避；</li>
 *   <li>连续 2 次心跳无 ACK 判定链路失活，主动断开重连。</li>
 * </ul>
 */
public final class QQOfficialWSClient {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/QQWS");

    /** 事件回调。 */
    public interface DispatchListener {
        /**
         * 处理一个事件。
         *
         * @param eventType 事件类型（如 {@code GROUP_AT_MESSAGE_CREATE}）
         * @param seq       事件序列号
         * @param payload   事件数据
         * @param eventId   事件外层 id（备用被动回复通道）
         * @throws Exception 处理失败 → <b>不推进 Resume 位点</b>，事件会被补发
         */
        void onDispatch(String eventType, Integer seq, JsonObject payload, String eventId) throws Exception;
    }

    /** 鉴权成功回调（READY 事件）。 */
    public interface ReadyListener {
        void onReady(JsonObject payload);
    }

    private final QQOfficialClient api;
    private final QQTokenManager tokenManager;
    private final int intents;
    private final DispatchListener dispatchListener;
    private final ReadyListener readyListener;
    private final QQReplyPool replyPool;

    /**
     * 连接/重连调度器（**单线程**）。
     *
     * <p>注意：{@code runForever()} 是无限循环并长期占用这条线程 —— 所以
     * 心跳**绝不能**用这个调度器，否则 {@code scheduleAtFixedRate} 永远
     * 排不到执行机会（这就是「Hello/Identify 正常、但 41 秒后没有心跳、
     * 60 秒被服务端 1006 踢掉」的根因）。
     */
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-QQWS-Sched");
                t.setDaemon(true);
                return t;
            });

    /** 心跳专用调度器（独立线程，避免被 runForever 饿死）。 */
    private final ScheduledExecutorService heartbeatScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-QQWS-Heartbeat");
                t.setDaemon(true);
                return t;
            });
    /**
     * 事件处理执行器（单线程，保事件顺序）。
     *
     * <p>dispatch 回调链里有 REST 请求（15s 超时），不能跑在 WS 接收线程；
     * 单线程还保证事件处理完成序与到达序一致 —— Resume 位点（ackedSeq）
     * 的推进依赖这个顺序，并发处理会让位点回退、重连后事件重复投递。
     */
    private volatile java.util.concurrent.ExecutorService dispatchExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-QQWS-Dispatch");
                t.setDaemon(true);
                return t;
            });
    private final HttpClient http;

    private final AtomicReferenceHolder socketHolder = new AtomicReferenceHolder();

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
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    /** 心跳代数：旧心跳任务醒来发现代数过期即退役（防双心跳并发）。 */
    private final AtomicInteger heartbeatGeneration = new AtomicInteger(0);
    private final AtomicInteger hbAckMiss = new AtomicInteger(0);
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
    private final Object sendLock = new Object();
    private final AtomicInteger lastCloseCode = new AtomicInteger(0);

    /** 连接代数：旧 socket 迟到回调不得污染新连接（状态/关闭码/帧处理）。 */
    private final AtomicInteger connectionGeneration = new AtomicInteger(0);
    /** 重连循环代数：disconnect/connect 后旧循环自退，防双循环。 */
    private final AtomicInteger loopGeneration = new AtomicInteger(0);
    /** 本次连接是否到过 READY/RESUMED（退避重置条件之一）。 */
    private volatile boolean reachedReady;
    private volatile String sessionId;
    /** 最新<b>收到</b>的 seq —— 心跳包 d 用。 */
    private volatile Integer lastSeq;
    /** 最新<b>处理完成</b>的 seq —— Resume 用。 */
    private volatile Integer ackedSeq;
    private volatile double heartbeatInterval = 30.0;
    private volatile boolean gotHello;

    private ScheduledFuture<?> heartbeatTask;

    /** 简单的原子引用包装（避免额外 import 泛型噪声）。 */
    private static final class AtomicReferenceHolder {
        private volatile WebSocket value;

        WebSocket get() {
            return value;
        }

        void set(WebSocket ws) {
            this.value = ws;
        }

        WebSocket getAndSet(WebSocket ws) {
            WebSocket old = this.value;
            this.value = ws;
            return old;
        }
    }

    public QQOfficialWSClient(QQOfficialClient api,
                              QQTokenManager tokenManager,
                              int intents,
                              QQReplyPool replyPool,
                              DispatchListener dispatchListener,
                              ReadyListener readyListener) {
        this.api = api;
        this.tokenManager = tokenManager;
        this.intents = intents;
        this.replyPool = replyPool;
        this.dispatchListener = dispatchListener;
        this.readyListener = readyListener;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    // ------------------------------------------------------------------ //
    // 连接管理
    // ------------------------------------------------------------------ //

    /** 启动连接（异步；幂等，disconnect 后可再次 connect）。 */
    public void connect() {
        if (!stopping.get() && loopRunning.get()) {
            return; // 已有重连循环在跑，重复 connect 不再起第二条
        }
        stopping.set(false);
        connected.set(false);
        reconnectRequested.set(false);
        // 保险：若事件执行器曾被关闭（历史 disconnect 路径或异常），重建它。
        // 否则 onMessage 里的 execute 会一直抛 RejectedExecutionException，
        // 表现为「连上了但所有消息都不处理」。
        if (dispatchExecutor == null || dispatchExecutor.isShutdown()) {
            dispatchExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-QQWS-Dispatch");
                t.setDaemon(true);
                return t;
            });
        }
        final int gen = loopGeneration.incrementAndGet();
        loopRunning.set(true);
        scheduler.execute(() -> {
            try {
                runForever(gen);
            } finally {
                // 只有当前代的循环退出才清标志，旧循环不得清掉新循环的
                if (gen == loopGeneration.get()) {
                    loopRunning.set(false);
                }
            }
        });
    }

    /** 重连循环是否在跑（connect 幂等守卫）。 */
    private final AtomicBoolean loopRunning = new AtomicBoolean(false);

    /** 断开并停止重连。 */
    public void disconnect() {
        stopping.set(true);
        connected.set(false);
        // 代数递增使旧重连循环/connectOnce 轮询尽快自退；
        // reconnectRequested 唤醒 connectOnce 的 15s 轮询等待
        connectionGeneration.incrementAndGet();
        loopGeneration.incrementAndGet();
        reconnectRequested.set(true);
        // 代数递增：彻底退役所有心跳任务
        heartbeatGeneration.incrementAndGet();
        ScheduledFuture<?> hb = heartbeatTask;
        if (hb != null) {
            hb.cancel(false);
        }
        // **不要 shutdown 这两个执行器**：它们是 final/volatile 的常驻资源，
        // 而 connect() 并不会重建它们。一旦 shutdown，同一实例再次 connect 时
        // 心跳调度与事件分发都会永远抛 RejectedExecutionException —— 表现为
        // 「断连重连后心跳不发、消息也不处理」（真机反馈「断连重连还连不上」）。
        // 它们是守护线程，随进程退出即可，无需在此回收。
        WebSocket ws = socketHolder.getAndSet(null);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 关闭失败无所谓：stopping 已置位，重连循环会退出
            }
        }
    }

    public boolean isConnected() {
        // 真实状态：READY 过 + socket 还在 + 未请求停止。
        // 旧实现只看 connected 标志，op:7/op:9 触发重连后若 onClose
        // 不回调，标志永远为 true，状态显示与实际脱节。
        return connected.get() && socketHolder.get() != null && !stopping.get();
    }

    public String getSessionId() {
        return sessionId;
    }

    public Integer getLastSeq() {
        return lastSeq;
    }

    public Integer getAckedSeq() {
        return ackedSeq;
    }

    public double getHeartbeatInterval() {
        return heartbeatInterval;
    }

    /**
     * 带指数退避的重连循环。
     *
     * <p>每次重连前重新获取 wss 网关地址 —— 官方 op:7 Reconnect 要求客户端
     * 换新地址（负载均衡调度）；固定旧地址可能反复命中故障节点。
     */
    private void runForever(int gen) {
        int backoff = 3;
        while (!stopping.get() && gen == loopGeneration.get()) {
            // **取出上次的关闭码并清零**：它只对「上一次尝试」有意义。
            // 不重置的后果：某次因 4014 断开后，即使后续已恢复，也会永远停在
            // 退避分支里不再真正连接（真机反馈「断连后重连还连不上」）。
            int prevClose = lastCloseCode.getAndSet(0);
            if (prevClose == 4014) {
                // 能力未开通/频率受限：退避递增，避免被服务端持续拒绝
                LOGGER.info("[QQ官方] {}s 后重试（等待开通能力/降低重连频率）", backoff);
                sleepChecking(gen, backoff * 1000L);
                backoff = Math.min(backoff * 2, 300);
                continue;
            }
            long connectStart = System.currentTimeMillis();
            try {
                String url = fetchWssUrl();
                gotHello = false;
                reachedReady = false;
                connectOnce(url, gen);
                // 退避重置条件：到过 READY/RESUMED **且**稳定连接 >=60s。
                // 旧实现收到 Hello 就重置 —— 服务端 Hello 后秒关时每 3s
                // 无限重连（连 /gateway 请求一起刷频率限制）。
                if (reachedReady
                        && System.currentTimeMillis() - connectStart >= 60_000) {
                    backoff = 3;
                }
            } catch (Exception e) {
                if (!stopping.get()) {
                    LOGGER.error("[QQ官方] WS 运行异常: {}", e.toString());
                }
            }
            connected.set(false);
            if (stopping.get() || gen != loopGeneration.get()) {
                return;
            }
            if (QQProtocol.isFatalCloseCode(lastCloseCode.get())
                    && lastCloseCode.get() != 4014) {
                // 致命码（4001/4002/4010-4013/4914/4915）：handleClose 已
                // 置 stopping，这里兜底确保不再重试（4014 走长退避等开通）
                LOGGER.error("[QQ官方] 致命关闭码 {}，停止重连", lastCloseCode.get());
                stopping.set(true);
                return;
            }
            LOGGER.info("[QQ官方] {}s 后重新连接", backoff);
            sleepChecking(gen, backoff * 1000L);
            backoff = Math.min(backoff * 2, 60);
        }
    }

    /** 取网关地址，失败回退默认地址。 */
    private String fetchWssUrl() {
        try {
            String url = api.getWssUrl();
            if (url != null && !url.isEmpty()) {
                return url;
            }
        } catch (Exception e) {
            LOGGER.warn("[QQ官方] 获取 wss 网关失败，使用默认地址: {}", e.toString());
        }
        return QQProtocol.DEFAULT_WSS;
    }

    /** 建立一次 WS 连接（阻塞到断开）。 */
    private void connectOnce(String url, int loopGen) throws Exception {
        // **开始即清重连标志**：上一次连接的 op:7/半死 abort 置的标志若
        // 残留到本次连接，15s 轮询会把刚建好的新连接误断一次
        reconnectRequested.set(false);
        final int gen = connectionGeneration.incrementAndGet();
        LOGGER.info("[QQ官方] 正在连接 {}", url);
        // JDK 的 WebSocket 没有 awaitClose()，用闩锁等 onClose 回调。
        java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
        WebSocket ws = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .buildAsync(URI.create(url), new WebSocket.Listener() {
                    @Override
                    public void onOpen(WebSocket webSocket) {
                        if (gen != connectionGeneration.get() || stopping.get()) {
                            try { webSocket.abort(); } catch (Exception ignored) { }
                            return;
                        }
                        LOGGER.info("[QQ官方] WebSocket 已连接，等待 Hello…");
                        // **onOpen 即装 holder**：Hello 可能在 buildAsync
                        // 返回、connectOnce 装 holder 之前到达，Identify
                        // 发送找不到 socket 会静默失败、挂死约 90s 才重连
                        socketHolder.set(webSocket);
                        lastCloseCode.set(0);
                        gotHello = false;
                        webSocket.request(1);
                    }

                    /** 分片累积：大事件帧分片时忽略 last 会 JSON 解析失败丢事件。 */
                    private final StringBuilder fragmentBuffer = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        fragmentBuffer.append(data);
                        if (last) {
                            String payload = fragmentBuffer.toString();
                            fragmentBuffer.setLength(0);
                            if (gen == connectionGeneration.get()) {
                                try {
                                    onMessage(payload);
                                } catch (Exception e) {
                                    LOGGER.error("[QQ官方] 消息处理异常: {}", e.toString());
                                }
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        if (gen == connectionGeneration.get()) {
                            handleClose(statusCode, reason);
                        }
                        closed.countDown();
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        LOGGER.warn("[QQ官方] WebSocket 错误: {}", error.toString());
                        if (gen == connectionGeneration.get()) {
                            handleClose(0, error.toString());
                        }
                        closed.countDown();
                    }
                })
                .get();
        // **握手窗口检查**：buildAsync 最长 15s，期间 disconnect() 只能 abort
        // holder 里已有的 socket。若这里不检查 stopping，握手成功后旧连接会
        // 装进 holder 继续收事件 → 与重连后的新连接并存 → 官方踢旧连接 →
        // 「掉线→重连→再掉线」循环（真机现象）。
        if (stopping.get() || gen != connectionGeneration.get()) {
            if (socketHolder.get() == ws) {
                socketHolder.set(null);
            }
            LOGGER.info("[QQ官方] 握手完成但已请求停止，关闭连接");
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
            closed.countDown();
            return;
        }
        socketHolder.set(ws);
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
            if (stopping.get() || loopGen != loopGeneration.get()
                    || gen != connectionGeneration.get()) {
                LOGGER.info("[QQ官方] 等待期间收到停止/代数过期，关闭连接");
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



    // ------------------------------------------------------------------ //
    // 消息处理
    // ------------------------------------------------------------------ //

    private void onMessage(String raw) {
        JsonObject data;
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            data = parsed.getAsJsonObject();
        } catch (Exception e) {
            LOGGER.warn("[QQ官方] 收到非 JSON 消息: {}", trim(raw, 200));
            return;
        }

        int op = data.has("op") && data.get("op").isJsonPrimitive()
                ? data.get("op").getAsInt() : -1;
        // 诊断：官方 WS 每一帧都记（定位握手/心跳问题必需）
        String frameType = data.has("t") && !data.get("t").isJsonNull()
                ? data.get("t").getAsString() : "";
        LOGGER.info("[QQ官方] 收到帧 op={} t={} seq={}", op, frameType,
                data.has("s") && !data.get("s").isJsonNull() ? data.get("s") : "-");

        if (op == QQProtocol.OP_HELLO) {
            double rawInterval = 30.0;
            if (data.has("d") && data.get("d").isJsonObject()) {
                JsonObject d = data.getAsJsonObject("d");
                if (d.has("heartbeat_interval")) {
                    try {
                        // 异常数据兜底：0/负值会空转风暴；超大值饿死心跳导致断连
                        rawInterval = Math.min(Math.max(
                                d.get("heartbeat_interval").getAsDouble() / 1000.0, 1.0), 300.0);
                    } catch (Exception ignored) {
                        rawInterval = 30.0;
                    }
                }
            }
            heartbeatInterval = rawInterval;
            LOGGER.info("[QQ官方] 收到 Hello，心跳间隔 {}s", heartbeatInterval);
            gotHello = true;
            // 发送放到独立线程：Listener 回调线程上做同步 sendText 等待会
            // 阻塞 selector，导致帧发不出去（Java 客户端与 Python 的差异点）
            final boolean resume = sessionId != null && !sessionId.isEmpty();
            // 注意：不能用 scheduler —— 它被 runForever() 的无限循环占满，
            // 任务会永远排队（真机验证：日志里连「发送 Identify」都不出现）。
            // heartbeatScheduler 是独立线程且只做短任务，适合承载发送。
            heartbeatScheduler.execute(() -> {
                if (resume) {
                    sendResume();
                } else {
                    sendIdentify();
                }
            });
            startHeartbeat();
        } else if (op == QQProtocol.OP_DISPATCH) {
            // 事件处理投递到独立单线程执行器：dispatch 回调链里有 REST 请求
            // （超时 15s），同步跑在接收线程会让消息风暴期间的接收堆积、
            // 心跳也发不出去（心跳任务独立调度不受影响，但 ACK 读会延迟）。
            // 与 OneBotClient 的死锁修复同款结构；单线程保事件顺序
            // （Resume 位点推进依赖处理完成序，乱序会让 ackedSeq 回退）。
            if (dispatchExecutor == null || stopping.get()) {
                return;
            }
            // **收到即记 seq**（接收线程）：心跳的 d 要「客户端收到的最新 s」。
            // 之前在 handleDispatch（处理线程）里记，队列一堵 lastSeq 就落后
            // 于真实接收进度 → 官方认为客户端掉线 → op:7 强制重连 → 循环。
            Integer seqNow = null;
            if (data.has("s") && data.get("s").isJsonPrimitive()) {
                try {
                    seqNow = data.get("s").getAsInt();
                } catch (Exception ignored) {
                }
            }
            if (seqNow != null) {
                lastSeq = seqNow;
            }
            final Integer seqForHandle = seqNow;
            try {
                dispatchExecutor.execute(() -> {
                    try {
                        handleDispatch(data, seqForHandle);
                    } catch (Exception e) {
                        // 鉴权/解析异常不应杀死 WS 读循环；记录后由服务端超时踢触发重连
                        LOGGER.error("[QQ官方] Dispatch 处理异常: {}", e.toString());
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // 执行器已关（disconnect 中），丢弃
            }
        } else if (op == QQProtocol.OP_HEARTBEAT_ACK) {
            hbAckMiss.set(0);
            LOGGER.info("[QQ官方] 心跳 ACK");
            LOGGER.debug("[QQ官方] 心跳 ACK");
        } else if (op == QQProtocol.OP_RECONNECT) {
            LOGGER.warn("[QQ官方] 服务端要求重连（op:7）");
            scheduleReconnect();
        } else if (op == QQProtocol.OP_INVALID_SESSION) {
            // 官方规范：d=false → resume 被拒，需全新 Identify；d=true 可重试 resume
            // d 的取值形态不保证是 JSON 布尔：可能是 false / "false" / 0，
            // 因此不能只认恰好是布尔 False —— 漏判会让「已被官方判死的
            // session」被继续 Resume → 再次被拒 → 死循环。
            JsonElement d = data.get("d");
            boolean isInvalid = d == null || d.isJsonNull()
                    || (d.isJsonPrimitive() && isExplicitFalse(d.getAsString()));
            if (isInvalid) {
                LOGGER.warn("[QQ官方] 会话失效（op:9 d=false），清除会话重新鉴权");
                clearSession();
            } else {
                LOGGER.warn("[QQ官方] 会话失效（op:9），稍后重试 Resume");
            }
            // 主动断开重连：官方发 op:9 只说明「本 session 作废」，不保证
            // 随后会关闭连接。若不主动重连，Identify 永远发不出去（Identify
            // 只在新连接的 Hello 之后发）→ 连接看似还在、实则已死，只能等
            // 心跳失活兜底（间隔最长 300s → 最坏情况离线近 10 分钟）。
            scheduleReconnect();
        } else {
            LOGGER.debug("[QQ官方] 未知 op:{} 消息: {}", op, trim(raw, 200));
        }
    }

    /** 判定是否为「显式假值」（false / "false" / 0 / "0"）。 */
    private static boolean isExplicitFalse(String s) {
        if (s == null) {
            return false;
        }
        String v = s.trim().toLowerCase();
        return v.equals("false") || v.equals("0");
    }

    /** 处理事件（seq 已在接收线程记入 lastSeq，这里只负责业务与 ackedSeq）。 */
    private void handleDispatch(JsonObject data, Integer seq) throws Exception {
        try {
            handleDispatchInner(data, seq);
        } catch (Exception e) {
            // 处理失败 → 不推进 ackedSeq。注意：Resume 用的是 lastSeq
            // （收到的最大序号），所以**这个事件不会被服务端补发** ——
            // 必须明确告警，否则会静默丢失（取舍见 sendResume 注释）。
            LOGGER.warn("[QQ官方] 事件处理失败，且不会由服务端补发（seq={}）：{}",
                    seq, e.toString());
            throw e;
        }
        // 处理完成才推进 Resume 位点（官方推荐做法）
        if (seq != null) {
            ackedSeq = seq;
        }
    }

    private void handleDispatchInner(JsonObject data, Integer seq) throws Exception {
        String eventType = data.has("t") && data.get("t").isJsonPrimitive()
                ? data.get("t").getAsString() : "";
        JsonObject payload = data.has("d") && data.get("d").isJsonObject()
                ? data.getAsJsonObject("d") : new JsonObject();

        if ("READY".equals(eventType)) {
            if (payload.has("session_id") && !payload.get("session_id").isJsonNull()) {
                sessionId = payload.get("session_id").getAsString();
            }
            JsonObject user = payload.has("user") && payload.get("user").isJsonObject()
                    ? payload.getAsJsonObject("user") : new JsonObject();
            connected.set(true);
            reachedReady = true;
            // 注意：这里**不要**清位点 —— READY 事件本身带 s（=1），外层会
            // 统一记录 lastSeq/ackedSeq；旧会话的位点作废已由「关闭码
            // 4006/4007/4900-4913」与「op:9 d=false」负责清理。
            String botId = user.has("id") && !user.get("id").isJsonNull()
                    ? user.get("id").getAsString() : "?";
            LOGGER.info("[QQ官方] 鉴权成功（READY），bot 开放平台 ID: {}；"
                    + Lang.t("k.688dd54d84"), botId);
            if (readyListener != null) {
                readyListener.onReady(payload);
            }
            return;
        }

        if ("RESUMED".equals(eventType)) {
            connected.set(true);
            reachedReady = true;
            LOGGER.info("[QQ官方] 会话恢复成功（RESUMED），开始接收补发事件");
            return;
        }

        if ("AT_MESSAGE_CREATE".equals(eventType) || "DIRECT_MESSAGE_CREATE".equals(eventType)) {
            // 频道类事件：官方群聊机器人常见场景不会订阅；若误订阅（配置
            // direct_message/guild_messages 开了但事件意外到达），显式忽略
            LOGGER.debug("[QQ官方] 忽略频道事件 {}", eventType);
            return;
        }

        if (dispatchListener != null) {
            String eventId = data.has("id") && !data.get("id").isJsonNull()
                    ? data.get("id").getAsString() : "";
            // 异常**重新抛出**：让调用方知道本事件未处理成功 → 不推进
            // Resume 位点 → 断线重连时服务端补发该事件。
            // 事件处理失败被静默吞掉 = 该事件永久丢失。
            dispatchListener.onDispatch(eventType, seq, payload, eventId);
        }
    }

    private void handleClose(int statusCode, String reason) {
        connected.set(false);
        socketHolder.set(null);
        lastCloseCode.set(statusCode);

        // ① 会话失效类：必须清空 sessionId/lastSeq，否则下次重连仍带旧
        //    session 去 Resume → 服务端再次拒绝 → 机器人永久离线。
        if (QQProtocol.isClearSessionCode(statusCode)) {
            clearSession();
            LOGGER.warn("[QQ官方] 关闭码 {}：会话已失效，"
                    + Lang.t("k.7baaea00e6"), statusCode);
        }

        // ② 已下架 / 已封禁：官方明确「不可以连接」→ 停止重连，避免刷屏
        if (QQProtocol.isBannedCode(statusCode)) {
            LOGGER.error("[QQ官方] 连接被拒(code={} reason={})：{} 已停止重连。",
                    statusCode, reason,
                    statusCode == 4914
                            ? Lang.t("k.12026d606a")
                            : Lang.t("k.2c525204be"));
            stopping.set(true);
            return;
        }

        if (statusCode == 4014) {
            // disallowed intents：机器人未开通对应能力，重连必然再被拒
            LOGGER.error("[QQ官方] 连接被拒(4014 disallowed intents)：机器人未开通所订阅的消息能力。\n"
                    + Lang.t("k.35f0b2a604")
                    + Lang.t("k.46658baed1")
                    + Lang.t("k.a10f9950b3")
                    + Lang.t("k.9b7b3a08ea")
                    + Lang.t("k.efb4d94aed"));
        } else if (QQProtocol.isFatalCloseCode(statusCode) && statusCode != 4014) {
            // 4001/4002（无效 opcode/payload）与 4010-4013 同属致命码：
            // isFatalCloseCode 以前定义了却无人调用，靠 3s 退避无限重连
            LOGGER.error("[QQ官方] 致命关闭码(code={} reason={})，已停止重连，"
                    + "请检查配置/权限后重启", statusCode, reason);
            stopping.set(true);
        } else if (QQProtocol.isAuthCloseCode(statusCode)) {
            // 鉴权/参数类错误：token 无效或 shard/version/intent 不合法
            LOGGER.error("[QQ官方] 鉴权/参数失败(code={} reason={})："
                    + Lang.t("k.09337e6799")
                    + Lang.t("k.9065bf3f66"), statusCode, reason);
            stopping.set(true);
        } else {
            LOGGER.info("[QQ官方] WebSocket 关闭 (code={} reason={})", statusCode, reason);
        }
    }

    private void clearSession() {
        sessionId = null;
        lastSeq = null;
        ackedSeq = null;
    }

    // ------------------------------------------------------------------ //
    // 发送控制帧
    // ------------------------------------------------------------------ //

    /**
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
                LOGGER.warn("[QQ官方] 发送 WS 帧超时（5s 未完成），判定半死连接，立即重连");
                // 半死连接（TCP 未断但写不出去）以前要等心跳连续失败 3 次
                // 才 abort，最坏拖 15 分钟假连接。超时即 abort 自愈。
                abortSocket();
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
    }

    private void sendIdentify() {
        String token;
        try {
            token = tokenManager.getToken();
        } catch (Exception e) {
            // token 取不到（负缓存期内/凭证错误）：主动重连走退避，
            // 而不是把异常抛给心跳调度线程后挂着无鉴权连接等服务端踢
            LOGGER.error("[QQ官方] Identify 前取 token 失败，重连退避: {}", e.toString());
            scheduleReconnect();
            return;
        }
        JsonObject d = new JsonObject();
        d.addProperty("token", "QQBot " + token);
        d.addProperty("intents", intents);
        JsonArray shard = new JsonArray();
        shard.add(0);
        shard.add(1);
        d.add("shard", shard);
        JsonObject properties = new JsonObject();
        properties.addProperty("$os", "linux");
        properties.addProperty("$browser", "keleserverlink");
        properties.addProperty("$device", "keleserverlink");
        d.add("properties", properties);

        JsonObject payload = new JsonObject();
        payload.addProperty("op", QQProtocol.OP_IDENTIFY);
        payload.add("d", d);

        LOGGER.info("[QQ官方] 发送 Identify（鉴权，intents={} shard=[0,1]）", intents);
        sendJson(payload);
    }

    private void sendResume() {
        String token;
        try {
            token = tokenManager.getToken();
        } catch (Exception e) {
            LOGGER.error("[QQ官方] Resume 前取 token 失败，重连退避: {}", e.toString());
            scheduleReconnect();
            return;
        }
        JsonObject d = new JsonObject();
        d.addProperty("token", "QQBot " + token);
        d.addProperty("session_id", sessionId);
        // Resume 的 seq 用**处理完成**的位点（ackedSeq），不是收到的
        // （lastSeq）—— 否则处理失败的事件会被跳过，永久丢失。
        // Resume 用**收到的最大序号**（官方语义：seq = 客户端最后收到的
        // 序号，服务端补发其后的事件）。用 ackedSeq（处理完成位点）时，
        // dispatch 队列里「已收到未处理完」的事件会被服务端重发 →
        // 同一事件处理两次（投票双倍、命令执行两遍，审查 D1）。
        // 代价：处理失败的事件不再补发，dispatch 失败处已加明确告警。
        int resumeSeq = lastSeq == null ? 0 : lastSeq;
        d.addProperty("seq", resumeSeq);

        JsonObject payload = new JsonObject();
        payload.addProperty("op", QQProtocol.OP_RESUME);
        payload.add("d", d);

        LOGGER.info("[QQ官方] 发送 Resume（恢复会话 {}，seq={}）", sessionId, resumeSeq);
        sendJson(payload);
    }

    /**
     * （重）启动心跳任务（代数 token 版，无竞态）。
     *
     * <p>每次 Hello 都调用。每代任务捕获启动时的代数；旧的未退出也不要紧
     * —— 它醒来后发现代数已过期会立即退出，不会再发送心跳，彻底避免
     * 「双心跳并发」。
     */
    private void startHeartbeat() {
        heartbeatGeneration.incrementAndGet();
        int gen = heartbeatGeneration.get();
        hbAckMiss.set(0);

        ScheduledFuture<?> old = heartbeatTask;
        if (old != null) {
            old.cancel(false);
        }

        long intervalMillis = (long) (heartbeatInterval * 1000);
        heartbeatTask = heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (stopping.get() || gen != heartbeatGeneration.get()) {
                return;
            }
            try {
                // 顺带清理回复池过期条目（零成本防内存增长）
                replyPool.cleanup();
            } catch (Exception ignored) {
                // 清理失败不影响心跳
            }
            JsonObject payload = new JsonObject();
            payload.addProperty("op", QQProtocol.OP_HEARTBEAT);
            if (lastSeq == null) {
                payload.add("d", JsonNull.INSTANCE);
            } else {
                payload.addProperty("d", lastSeq);
            }
            boolean ok = sendJson(payload);
            LOGGER.info("[QQ官方] 心跳发送 seq={} ok={}", lastSeq, ok);
            if (!ok) {
                // 发送失败单独计数：「帧没发出去」和「发了但服务端没回 ACK」是
                // 两种完全不同的故障。混在一起统计时，一次瞬时网络抖动就会被
                // 放大成假掉线（真机反馈：心跳发送失败后 status 直接变未连接）。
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
            }
        }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    /** 主动断开当前连接（不置 stopping），由重连循环接管。 */
    private void abortSocket() {
        // 与 scheduleReconnect 一致：置重连标志，否则 connectOnce
        // 的超时轮询看不出「需要重连」，会白等 15 秒才醒
        reconnectRequested.set(true);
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

    private void scheduleReconnect() {
        // 先置标志：即使 abort 后回调不触发，connectOnce 的轮询也会退出
        reconnectRequested.set(true);
        connected.set(false);
        WebSocket ws = socketHolder.getAndSet(null);
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }

    /** 分片睡眠：disconnect/connect 后旧循环尽快让出单线程 scheduler。 */
    private void sleepChecking(int gen, long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (!stopping.get() && gen == loopGeneration.get()) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) {
                return;
            }
            sleep(Math.min(remain, 1000L));
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
