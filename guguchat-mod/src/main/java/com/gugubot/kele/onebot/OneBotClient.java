package com.gugubot.kele.onebot;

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
 * {@link java.net.http.WebSocket} 客户端连到 OneBot 实现（gensokyo /
 * NapCat / Lagrange 等）的 WS 服务端。这对单端口的面板服很关键：
 * mod 不占端口，端口由 OneBot 实现自己管。
 *
 * <p>支持两种接入方式：
 * <ul>
 *   <li><b>正向 WS</b>：mod 连 {@code ws://host:port/path}（默认）</li>
 *   <li><b>反向 WS</b>：mod 监听 {@code ws://0.0.0.0:port}，由 OneBot
 *       实现连过来（需要 mod 占用一个端口，仅在用户显式配置时启用）</li>
 * </ul>
 */
public final class OneBotClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("KeleServerLink/OneBot");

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
    private final int reconnectSeconds;
    private final EventListener eventListener;
    private final StateListener stateListener;

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-OneBot-Sched");
                t.setDaemon(true);
                return t;
            });
    /**
     * 事件处理执行器（单线程，保事件顺序）。
     *
     * <p>为什么必须单独一条线程：事件回调链会走到命令回复（callAction
     * 同步等响应）—— 响应依赖 WS 接收线程继续读消息。若在接收线程里
     * 同步处理事件，就是「自己等自己」死锁。与接收解耦后，接收线程只做
     * 解析与投递，回调链随便阻塞都不影响收消息。
     */
    private volatile java.util.concurrent.ExecutorService eventExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "KeleServerLink-OneBot-Events");
                t.setDaemon(true);
                return t;
            });
    private final HttpClient http;
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicLong echoCounter = new AtomicLong(0);
    private final Map<String, CompletableFuture<JsonObject>> pendingActions = new ConcurrentHashMap<>();

    private volatile WebSocket socket;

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

    /** 启动连接（异步，自动重连）。 */
    public void start() {
        stopping.set(false);
        scheduler.execute(this::runForever);
    }

    /** 停止连接。 */
    public void stop() {
        stopping.set(true);
        connected.set(false);
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
                // 忽略
            }
        }
        scheduler.shutdownNow();
        if (eventExecutor != null) {
            eventExecutor.shutdownNow();
        }
    }

    public boolean isConnected() {
        return connected.get();
    }

    public String getUrl() {
        return url;
    }

    /**
     * 带指数退避的重连循环。
     *
     * <p>退避策略与 OneBot 实现无关：固定 5s 起、逐步涨到 60s。
     */
    private void runForever() {
        int backoff = 5;
        while (!stopping.get()) {
            try {
                connectOnce();
                backoff = 5;
            } catch (Exception e) {
                LOGGER.warn("[OneBot] 连接失败: {}", e.toString());
            }
            if (stopping.get()) {
                return;
            }
            LOGGER.info("[OneBot] {}s 后重连", backoff);
            try {
                Thread.sleep(backoff * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            backoff = Math.min(backoff * 2, 60);
        }
    }

    private void connectOnce() throws Exception {
        LOGGER.info("[OneBot] 正在连接 {}", url);
        // JDK 的 WebSocket 没有 awaitClose()，用闩锁等 onClose 回调。
        java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
        WebSocket.Builder builder = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(15));
        // OneBot v11 正向 WS 鉴权：Authorization: Bearer <token>。
        // 之前 accessToken 存了但从未用上 —— 需要 token 的 OneBot 实现
        // （gensokyo ws_server_token / NapCat token）会直接拒绝连接
        // （真机验证抓到：模拟器回 4001 bad token，mod 无限重连）。
        if (!accessToken.isEmpty()) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        WebSocket ws = builder
                .buildAsync(URI.create(url), new WebSocket.Listener() {

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        socket = webSocket;
                        connected.set(true);
                        LOGGER.info("[OneBot] 已连接 {}", url);
                        if (stateListener != null) {
                            stateListener.onConnected();
                        }
                        webSocket.request(1);
                    }

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        try {
                            handleMessage(data.toString());
                        } catch (Exception e) {
                            LOGGER.error("[OneBot] 消息处理异常: {}", e.toString());
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        connected.set(false);
                        LOGGER.info("[OneBot] 连接关闭 (code={} reason={})", statusCode, reason);
                        if (stateListener != null) {
                            stateListener.onDisconnected("code=" + statusCode + " " + (reason == null ? "" : reason));
                        }
                        closed.countDown();
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        connected.set(false);
                        LOGGER.warn("[OneBot] 连接错误: {}", error.toString());
                        if (stateListener != null) {
                            stateListener.onDisconnected(error.toString());
                        }
                        closed.countDown();
                    }
                })
                .get();
        socket = ws;
        closed.await();
    }

    // ------------------------------------------------------------------ //
    // 消息处理
    // ------------------------------------------------------------------ //

    private void handleMessage(String raw) {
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
                // stop() 已关执行器，丢弃（连接都在关闭了）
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
            throw new IllegalStateException("OneBot 未连接");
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
            throw new IllegalStateException("OneBot 未连接");
        }
        try {
            ws.sendText(payload.toString(), true);
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 发送失败: " + e.getMessage(), e);
        }

        try {
            JsonObject resp = future.get(timeoutSeconds, TimeUnit.SECONDS);
            return resp;
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 动作超时: " + action, e);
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
