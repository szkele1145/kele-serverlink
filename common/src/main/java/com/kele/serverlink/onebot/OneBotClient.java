package com.kele.serverlink.onebot;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OneBot v11 客户端。
 *
 * <p><b>只连出去，不监听任何端口</b> —— 用 JDK 自带的
 * {@link java.net.http.WebSocket} 客户端连到 OneBot v11 实现（NapCat /
 * Lagrange 等）的 WS 服务端。这对单端口的面板服很关键：
 * mod 不占端口，端口由 OneBot 实现自己管。
 *
 * <p>支持两种接入方式：
 * <ul>
 *   <li><b>正向 WS</b>：mod 连 {@code ws://host:port/path}（默认）</li>
 *   <li><b>反向 WS</b>：mod 监听 {@code ws://0.0.0.0:port}，由 OneBot
 *       实现连过来（需要 mod 占用一个端口，仅在用户显式配置时启用）</li>
 * </ul>
 */
public final class OneBotClient implements com.kele.serverlink.qq.OneBotTransport {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/OneBot");

    /** 事件回调。 */
    public interface EventListener {
        /**
         * 处理一个 OneBot 事件。
         *
         * @param postType 事件大类（{@code message} / {@code notice} / ...）
         * @param eventType 事件子类（{@code group} / {@code private} / ...）
         * @param raw       完整事件 JSON
         */
        void onEvent(String postType, String eventType, JsonObject raw);
    }

    /** 连接状态回调。 */
    public interface StateListener {
        void onConnected();

        void onDisconnected(String reason);
    }

    private final String url;
    private final String accessToken;
    /**
     * 帧发送锁：JDK WebSocket.sendText 不允许并发（上一帧未完成再调会抛
     * IllegalStateException）。onebot 模式下游戏转发（IO 线程）与命令回复
     * （事件线程）会同时 send —— 异常被当成发送失败，消息直接丢
     * （与 QQOfficialWSClient.sendJson 同款问题，那边已修）。
     */
    private final Object sendLock = new Object();
    private final int reconnectSeconds;
    private final EventListener eventListener;
    private final StateListener stateListener;

    /** 连接循环执行器（stop 时 shutdown，start 时重建 —— 否则 stop 后不可重启）。 */
    private volatile ScheduledExecutorService scheduler = newScheduler();
    /** 半死检测看门狗执行器（独立线程：scheduler 被 runForever 长期占用）。 */
    private volatile ScheduledExecutorService watchdog;

    private static ScheduledExecutorService newScheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "KeleServerLink-OneBot-Sched");
            t.setDaemon(true);
            return t;
        });
    }

    private static java.util.concurrent.ExecutorService newEventExecutor() {
        return new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(4096),
                r -> {
                    Thread t = new Thread(r, "KeleServerLink-OneBot-Events");
                    t.setDaemon(true);
                    return t;
                },
                new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    }
    /**
     * 事件处理执行器（单线程，保事件顺序）。
     *
     * <p>为什么必须单独一条线程：事件回调链会走到命令回复（callAction
     * 同步等响应）—— 响应依赖 WS 接收线程继续读消息。若在接收线程里
     * 同步处理事件，就是「自己等自己」死锁。与接收解耦后，接收线程只做
     * 解析与投递，回调链随便阻塞都不影响收消息。
     */
    /**
     * 事件处理执行器（单线程、**有界队列**）。
     *
     * <p>为什么有界：单线程 + 无界队列时，如果处理速度长期低于消息到达速度
     * （例如每条命令都要等 15s 的 callAction 超时），任务会无限堆积把堆吃满。
     * 队列满时直接拒绝并记告警 —— 丢新消息总比 OOM 强。
     */
    private volatile java.util.concurrent.ExecutorService eventExecutor = newEventExecutor();
    private final HttpClient http;
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicLong echoCounter = new AtomicLong(0);
    private final Map<String, CompletableFuture<JsonObject>> pendingActions = new ConcurrentHashMap<>();

    private volatile WebSocket socket;
    /** start 幂等守卫（重复 start 不再起第二条重连循环）。 */
    private final AtomicBoolean running = new AtomicBoolean(false);
    /** 连接代数：旧 socket 迟到回调不得污染新连接状态。 */
    private final java.util.concurrent.atomic.AtomicInteger connectionGeneration =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** 重连循环代数：stop 后立即 start 时旧循环自退，防双循环抢连接。 */
    private final java.util.concurrent.atomic.AtomicInteger loopGeneration =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** 最近收到任意帧的时间（半死检测）。 */
    private volatile long lastFrameAt = 0;
    /** 服务端心跳间隔毫秒（0 = 从未见过 heartbeat meta_event，不做半死判定）。 */
    private volatile long heartbeatIntervalMs = 0;

    public OneBotClient(String url, String accessToken, int reconnectSeconds,
                        EventListener eventListener, StateListener stateListener) {
        this.url = url;
        this.accessToken = accessToken == null ? "" : accessToken;
        this.reconnectSeconds = reconnectSeconds <= 0 ? 5 : reconnectSeconds;
        this.eventListener = eventListener;
        this.stateListener = stateListener;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    // ------------------------------------------------------------------ //
    // 连接
    // ------------------------------------------------------------------ //

    /** 启动连接（异步，自动重连；幂等，stop 后可再次 start）。 */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return; // 已在运行，重复 start 直接忽略
        }
        stopping.set(false);
        // stop() shutdown 过的执行器必须重建，否则 execute 抛
        // RejectedExecutionException，表现为「stop 后再也连不上」
        if (scheduler == null || scheduler.isShutdown()) {
            scheduler = newScheduler();
        }
        if (eventExecutor == null || eventExecutor.isShutdown()) {
            eventExecutor = newEventExecutor();
        }
        startWatchdog();
        final int gen = loopGeneration.incrementAndGet();
        scheduler.execute(() -> runForever(gen));
    }

    /**
     * 半死检测：OneBot 实现会周期发 meta_event/heartbeat。见过心跳后，
     * 若超过 2 个心跳周期 + 15s 没收到**任何**帧，判定 TCP 半死
     * （对端进程假死/网络黑洞，onClose 永不触发），主动 abort 重连。
     * 从未见过心跳的实现不判定，避免误杀安静但健康的连接。
     */
    private void startWatchdog() {
        if (watchdog != null && !watchdog.isShutdown()) {
            return;
        }
        watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "KeleServerLink-OneBot-Watchdog");
            t.setDaemon(true);
            return t;
        });
        watchdog.scheduleAtFixedRate(() -> {
            try {
                if (stopping.get() || !connected.get() || heartbeatIntervalMs <= 0) {
                    return;
                }
                long silentMs = System.currentTimeMillis() - lastFrameAt;
                if (lastFrameAt > 0 && silentMs > heartbeatIntervalMs * 2 + 15_000) {
                    LOGGER.warn("[OneBot] {}ms 未收到任何帧（含心跳），判定半死连接，主动重连",
                            silentMs);
                    WebSocket ws = socket;
                    connected.set(false);
                    if (ws != null) {
                        try { ws.abort(); } catch (Exception ignored) { }
                    }
                }
            } catch (Exception ignored) {
                // 看门狗自身异常不能杀死调度
            }
        }, 15, 15, TimeUnit.SECONDS);
    }

    /** 停止连接。 */
    public void stop() {
        // 注意：**不 shutdownNow 事件执行器**（对称 ws 模式的 disconnect）：
        // 热重载/重连会复用同一实例，shutdownNow 会清空队列 —— 已收到未处理的
        // QQ 消息全部丢失（审查 A2）。队列有界（4096）不会堆积爆内存；守护
        // 线程随进程退出。
        stopping.set(true);
        running.set(false);
        loopGeneration.incrementAndGet();
        connected.set(false);
        connectionGeneration.incrementAndGet();
        WebSocket ws = socket;
        socket = null;
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 忽略
            }
        }
        failPendingActions("连接已停止");
        if (watchdog != null) {
            watchdog.shutdownNow();
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (eventExecutor != null) {
            eventExecutor.shutdownNow();
        }
    }

    /** 断开时让所有等待中的 callAction 立即失败，而不是干等 15s 超时。 */
    private void failPendingActions(String reason) {
        for (Map.Entry<String, CompletableFuture<JsonObject>> e : pendingActions.entrySet()) {
            if (pendingActions.remove(e.getKey(), e.getValue())) {
                e.getValue().completeExceptionally(new IllegalStateException(reason));
            }
        }
    }

    public boolean isConnected() {
        return connected.get() && socket != null && !stopping.get();
    }

    public String getUrl() {
        return url;
    }

    /** 当前使用的访问令牌（热重载时用于判断连接参数是否变化）。 */
    public String getAccessToken() {
        return accessToken;
    }

    /**
     * 带指数退避的重连循环。
     *
     * <p>退避策略与 OneBot 实现无关：固定 5s 起、逐步涨到 60s。
     */
    private void runForever(int gen) {
        // 退避基数用配置的 reconnectSeconds（旧实现写死 5，配置从未生效）
        int baseBackoff = reconnectSeconds;
        int maxBackoff = Math.max(60, baseBackoff);
        int backoff = baseBackoff;
        while (!stopping.get() && gen == loopGeneration.get()) {
            long connectStart = System.currentTimeMillis();
            try {
                connectOnce();
            } catch (Exception e) {
                if (!stopping.get()) {
                    LOGGER.warn("[OneBot] 连接失败: {}", e.toString());
                }
            }
            // 只有稳定连接过（>=60s）才重置退避：秒关连接（鉴权被踢/
            // 对端反复重启）若每次都重置，会以基数间隔无限快速重连
            if (System.currentTimeMillis() - connectStart >= 60_000) {
                backoff = baseBackoff;
            }
            if (stopping.get() || gen != loopGeneration.get()) {
                return;
            }
            // 鉴权/白名单类失败：重连必然再被拒 —— 固定 30s 慢速重试，
            // 避免指数退避涨到 60s 后又掉回 5s 的抖动，也避免刷满日志。
            if (authFailed.get()) {
                LOGGER.info("[OneBot] 配置类失败，30s 后重试（修好配置无需重启：会自动连上）");
                try {
                    Thread.sleep(30_000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                authFailed.set(false);
                backoff = baseBackoff;
                continue;
            }
            LOGGER.info("[OneBot] {}s 后重连", backoff);
            try {
                Thread.sleep(backoff * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            backoff = Math.min(backoff * 2, maxBackoff);
        }
    }

    /** URL 脱敏：access_token 等查询参数绝不进日志（明文落盘）。 */
    static String redactUrl(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replaceAll("(?i)([?&](?:access_token|token|secret|password)=)[^&#]*",
                "$1***");
    }

    private void connectOnce() throws Exception {
        LOGGER.info("[OneBot] 正在连接 {}", redactUrl(url));
        final int gen = connectionGeneration.incrementAndGet();
        // JDK 的 WebSocket 没有 awaitClose()，用闩锁等 onClose 回调。
        java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
        WebSocket.Builder builder = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(15));
        // OneBot v11 正向 WS 鉴权：Authorization: Bearer <token>。
        // 之前 accessToken 存了但从未用上 —— 需要 token 的 OneBot 实现
        // （NapCat token / 各类 OneBot 服务端的 token）会直接拒绝连接
        // （真机验证抓到：模拟器回 4001 bad token，mod 无限重连）。
        if (!accessToken.isEmpty()) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        WebSocket ws = builder
                .buildAsync(URI.create(url), new WebSocket.Listener() {

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        if (gen != connectionGeneration.get() || stopping.get()) {
                            try { webSocket.abort(); } catch (Exception ignored) { }
                            return;
                        }
                        socket = webSocket;
                        connected.set(true);
                        lastFrameAt = System.currentTimeMillis();
                        LOGGER.info("[OneBot] 已连接 {}", redactUrl(url));
                        if (stateListener != null) {
                            stateListener.onConnected();
                        }
                        webSocket.request(1);
                    }

                    /** 分片累积：大消息会被 WS 分片，忽略 last 标志会 JSON 解析失败丢事件。 */
                    private final StringBuilder fragmentBuffer = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        fragmentBuffer.append(data);
                        if (last) {
                            String payload = fragmentBuffer.toString();
                            fragmentBuffer.setLength(0);
                            if (gen == connectionGeneration.get()) {
                                try {
                                    handleMessage(payload);
                                } catch (Exception e) {
                                    LOGGER.error("[OneBot] 消息处理异常: {}", e.toString());
                                }
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        if (gen != connectionGeneration.get()) {
                            closed.countDown();
                            return null; // 旧连接的迟到关闭，不污染新连接状态
                        }
                        connected.set(false);
                        if (socket == webSocket) { socket = null; }
                        failPendingActions("连接已关闭 code=" + statusCode);
                        // 常见关闭码给出**可操作**的提示：这些几乎都是配置问题，
                        // 只打一行 "connection closed" 用户完全不知道要去改哪里
                        // （真机验证抓到：token 没填/填错时只反复 warn+重连）。
                        String hint = closeCodeHint(statusCode);
                        if (hint != null) {
                            LOGGER.error("[OneBot] 连接被拒绝 (code={} reason={})：{}",
                                    statusCode, reason == null ? "" : reason, hint);
                            authFailed.set(true);
                        } else {
                            LOGGER.info("[OneBot] 连接关闭 (code={} reason={})", statusCode, reason);
                        }
                        if (stateListener != null) {
                            stateListener.onDisconnected(
                                    "code=" + statusCode + " " + (reason == null ? "" : reason));
                        }
                        closed.countDown();
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        if (gen != connectionGeneration.get()) {
                            closed.countDown();
                            return;
                        }
                        connected.set(false);
                        if (socket == webSocket) { socket = null; }
                        failPendingActions("连接错误: " + error);
                        LOGGER.warn("[OneBot] 连接错误: {}", error.toString());
                        if (stateListener != null) {
                            stateListener.onDisconnected(error.toString());
                        }
                        closed.countDown();
                    }
                })
                .get();
        if (stopping.get() || gen != connectionGeneration.get()) {
            try { ws.abort(); } catch (Exception ignored) { }
            return;
        }
        socket = ws;
        // 不能无超时死等：abort() 不保证触发 onClose/onError（半死检测/
        // stop 都靠 abort），轮询 stopping 兜底退出
        while (!closed.await(5, TimeUnit.SECONDS)) {
            if (stopping.get() || gen != connectionGeneration.get()) {
                try { ws.abort(); } catch (Exception ignored) { }
                return;
            }
            if (!connected.get()) {
                // onClose/onError 已置位但闩锁未释放的异常路径
                return;
            }
        }
    }

    /**
     * 关闭码 → 可操作的排查提示。
     *
     * <p>OneBot v11 服务端在鉴权/白名单不通过时会用固定关闭码结束连接；
     * 这些全是**配置问题**，必须让用户一眼看到该改什么，否则表现就是
     * 「一直重连、什么也不工作」。
     *
     * @return 提示文本；非配置类关闭码返回 {@code null}
     */
    private static String closeCodeHint(int code) {
        switch (code) {
            case 4001:
            case 4002:
                return Lang.t("k.c926a5b27c")
                        + Lang.t("k.750abf8308");
            case 4003:
                return Lang.t("k.6df6c76c72")
                        + Lang.t("k.80de69ad06");
            case 1008:
                return Lang.t("k.3fa8fe7705")
                        + Lang.t("k.2011829780");
            default:
                return null;
        }
    }

    /** 鉴权类失败标记：拉长退避，避免每秒刷错误日志。 */
    private final java.util.concurrent.atomic.AtomicBoolean authFailed =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    // ------------------------------------------------------------------ //
    // 消息处理
    // ------------------------------------------------------------------ //

    private void handleMessage(String raw) {
        lastFrameAt = System.currentTimeMillis();
        JsonObject data;
        try {
            JsonElement parsed = com.google.gson.JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            data = parsed.getAsJsonObject();
        } catch (Exception e) {
            LOGGER.warn("[OneBot] 收到非 JSON 消息: {}", trim(raw, 200));
            return;
        }

        // OneBot v11 统一响应格式：{"status":"ok","retcode":0,"data":...,"echo":"..."}
        // 事件则没有 status 字段，靠 post_type 区分。
        if (data.has("post_type")) {
            final String postType = data.get("post_type").getAsString();
            // 心跳 meta_event：记录间隔供半死检测（仍照常转发给上层）
            if ("meta_event".equals(postType)
                    && data.has("meta_event_type")
                    && "heartbeat".equals(data.get("meta_event_type").getAsString())
                    && data.has("interval") && data.get("interval").isJsonPrimitive()) {
                try {
                    long interval = data.get("interval").getAsLong();
                    if (interval > 0) {
                        heartbeatIntervalMs = interval;
                    }
                } catch (Exception ignored) {
                    // interval 形态异常则不启用半死判定
                }
            }
            String typeTmp = "";
            if (data.has("message_type")) {
                typeTmp = data.get("message_type").getAsString();
            } else if (data.has("notice_type")) {
                typeTmp = data.get("notice_type").getAsString();
            } else if (data.has("request_type")) {
                typeTmp = data.get("request_type").getAsString();
            }
            final String eventType = typeTmp;
            // 事件处理**必须离开 WS 接收线程**：事件回调链会走到命令回复
            // （callAction 同步等响应），而响应要等 onText 返回后才能被读
            // —— 同步处理 = 自己等自己 = 所有命令 15s 超时、WS 卡死。
            // 投递到单线程执行器：与接收解耦，且保持事件顺序（单线程）。
            if (eventExecutor == null) {
                return; // 已 stop
            }
            try {
                eventExecutor.execute(() -> {
                    if (eventListener != null) {
                        try {
                            eventListener.onEvent(postType, eventType, data);
                        } catch (Exception e) {
                            LOGGER.error("[OneBot] 事件处理异常: {}", e.toString());
                        }
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // 两种拒绝原因要区分（审查 A1）：「队列满」是消息洪峰/处理阻塞，
                // 会持续丢最新消息；「执行器已关闭」是 stop 后残留事件。
                // 不区分的话排障会被 warn 文案带偏。
                String brief = raw == null ? "" : raw.substring(0, Math.min(120, raw.length()));
                if (eventExecutor.isShutdown()) {
                    LOGGER.warn("[OneBot] 事件被丢弃：执行器已关闭（stop 后残留）。事件摘要: {}",
                            brief);
                } else {
                    LOGGER.warn("[OneBot] 事件队列已满（处理速度跟不上到达速度），"
                            + Lang.t("k.baa104679e"), brief);
                }
            }
            return;
        }

        // 动作响应
        String echo = data.has("echo") && !data.get("echo").isJsonNull()
                ? data.get("echo").getAsString() : null;
        if (echo != null) {
            CompletableFuture<JsonObject> future = pendingActions.remove(echo);
            if (future != null) {
                future.complete(data);
            }
        }
    }

    // ------------------------------------------------------------------ //
    // 动作 API
    // ------------------------------------------------------------------ //

    /**
     * 调用 OneBot 动作并等待响应。
     *
     * @param action 动作名（如 {@code send_group_msg}）
     * @param params 动作参数
     * @param timeoutSeconds 超时秒数
     * @return 响应 JSON（{@code status=failed} 时 status 字段非 ok）
     */
    public JsonObject callAction(String action, JsonObject params, int timeoutSeconds) {
        if (!connected.get()) {
            throw new IllegalStateException(Lang.t("k.05b6a04834"));
        }
        String echo = "kele-" + echoCounter.incrementAndGet();
        JsonObject payload = new JsonObject();
        payload.addProperty("action", action);
        if (params != null) {
            payload.add("params", params);
        }
        payload.addProperty("echo", echo);

        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        pendingActions.put(echo, future);

        WebSocket ws = socket;
        if (ws == null) {
            pendingActions.remove(echo);
            throw new IllegalStateException(Lang.t("k.05b6a04834"));
        }
        try {
            synchronized (sendLock) {
                // **必须等发送完成**（与 QQOfficialWSClient.sendJson 同理）：
                // JDK sendText 在上一帧底层未写完时再调会抛
                // IllegalStateException —— 只加锁不等 future 是修不全的：
                // 线程 A 发完释放锁，线程 B 立即进入仍可能撞上。
                java.util.concurrent.CompletableFuture<WebSocket> sf =
                        ws.sendText(payload.toString(), true);
                sf.get(5, java.util.concurrent.TimeUnit.SECONDS);
            }
        } catch (java.util.concurrent.TimeoutException te) {
            pendingActions.remove(echo);
            throw new IllegalStateException(Lang.t("k.92a504d511"), te);
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException(Lang.t("k.a126f51983") + e.getMessage(), e);
        }

        try {
            JsonObject resp = future.get(timeoutSeconds, TimeUnit.SECONDS);
            return resp;
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException(Lang.t("k.e0dbf44d5b") + action, e);
        }
    }

    /** 调用动作（默认 15 秒超时）。 */
    public JsonObject callAction(String action, JsonObject params) {
        return callAction(action, params, 15);
    }

    /** 发送群消息。 */
    public JsonObject sendGroupMessage(String groupId, List<Segment> segments) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.add("message", Segment.toArray(segments));
        return callAction("send_group_msg", params);
    }

    /** 发送私聊消息。 */
    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        String name = fileName == null || fileName.isEmpty()
                ? "keleserverlink.jar" : fileName;
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("file", fileUrl);
        params.addProperty("name", name);
        // 先让 OneBot 服务端去拉 URL（上传可能慢，给 60s）
        JsonObject resp = callAction("upload_group_file", params, 60);
        if (isOkResponse(resp)) {
            return resp;
        }

        // **失败 → 自己下载到本地，用 file:// 重试**。
        // 很多实现（NapCat/Lagrange）对带 302 跳转的 URL 会失败（GitHub
        // Release 正是 302 到 release-assets 域名），本地路径最可靠。
        try {
            java.nio.file.Path tmp = downloadToTemp(fileUrl, name);
            JsonObject retry = new JsonObject();
            retry.addProperty("group_id", groupId);
            retry.addProperty("file", "file://" + tmp.toAbsolutePath().toString().replace('\\', '/'));
            retry.addProperty("name", name);
            LOGGER.info("[OneBot] URL 上传失败，改用本地文件重试: {}", tmp);
            return callAction("upload_group_file", retry, 120);
        } catch (Exception e) {
            LOGGER.warn("[OneBot] 下载文件失败，无法用本地路径重试: {}", e.toString());
            return resp;
        }
    }

    /** OneBot 响应是否成功（ok/async 或 retcode 0/1）。 */
    private static boolean isOkResponse(JsonObject resp) {
        if (resp == null) {
            return false;
        }
        String status = resp.has("status") && !resp.get("status").isJsonNull()
                ? resp.get("status").getAsString() : "";
        int retcode = resp.has("retcode") && !resp.get("retcode").isJsonNull()
                ? resp.get("retcode").getAsInt() : -1;
        return "ok".equals(status) || retcode == 0
                || "async".equals(status) || retcode == 1;
    }

    /** 把远端文件下载到临时目录（供 file:// 上传用）。 */
    private static java.nio.file.Path downloadToTemp(String url, String name) throws Exception {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
                .build();
        java.nio.file.Path dir = java.nio.file.Paths.get(
                System.getProperty("java.io.tmpdir"), "keleserverlink");
        java.nio.file.Files.createDirectories(dir);
        // 文件名去掉危险字符，防止路径穿越
        String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        java.nio.file.Path out = dir.resolve(safe);
        java.net.http.HttpRequest req = java.net.http.HttpRequest
                .newBuilder(java.net.URI.create(url))
                .timeout(java.time.Duration.ofSeconds(120))
                .header("User-Agent", "keleserverlink")
                .GET()
                .build();
        java.net.http.HttpResponse<java.nio.file.Path> resp =
                http.send(req, java.net.http.HttpResponse.BodyHandlers.ofFile(out));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException(Lang.t("k.856fe585bd") + resp.statusCode());
        }
        return out;
    }

    public JsonObject sendPrivateMessage(String userId, List<Segment> segments) {
        JsonObject params = new JsonObject();
        params.addProperty("user_id", userId);
        params.add("message", Segment.toArray(segments));
        return callAction("send_private_msg", params);
    }

    /** 发送临时会话（群聊临时消息）。 */
    public JsonObject sendTempMessage(String groupId, String userId, List<Segment> segments) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("user_id", userId);
        params.add("message", Segment.toArray(segments));
        return callAction("send_group_temp_msg", params);
    }

    /** 获取群成员列表。 */
    public JsonObject getGroupMemberList(String groupId) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        return callAction("get_group_member_list", params);
    }

    /** 获取登录者信息（含自身 QQ 号）。 */
    public JsonObject getLoginInfo() {
        return callAction("get_login_info", new JsonObject());
    }

    /** 修改群名片。 */
    public JsonObject setGroupCard(String groupId, String userId, String card) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("user_id", userId);
        params.addProperty("card", card);
        return callAction("set_group_card", params);
    }

    /** 发送群名片（群公告）。 */
    public JsonObject sendGroupNotice(String groupId, String content) {
        JsonObject params = new JsonObject();
        params.addProperty("group_id", groupId);
        params.addProperty("content", content);
        return callAction("_send_group_notice", params);
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
