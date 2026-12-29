package com.kele.serverlink.discord;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kele.serverlink.gateway.ChatGateway;
import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.util.KeleFileLog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Discord 网关实现（Gateway WebSocket v10 + REST 发消息）。
 *
 * <p><b>Discord 的连接模型</b>（比 TG 复杂，三步）：
 * <ol>
 *   <li>{@code GET /gateway/bot} → 拿到 wss 地址</li>
 *   <li>连上 WS，收到 {@code HELLO}（含 heartbeat_interval 毫秒）</li>
 *   <li>周期性发 {@code {"op":1,"d":seq} } 心跳；序列号 d 要连续递增，
 *       客户端发心跳的 seq 必须与服务端期望一致，否则断连。</li>
 * </ol>
 *
 * <p>还要维护会话标识：{@code {"op":0,"d":{"session_id","seq","resume_gateway_url"}}}，
 * 重连时用它 resume，避免丢消息。
 */
public final class DiscordGateway implements ChatGateway {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Discord");

    /** 平台标识。 */
    public static final String PLATFORM = "Discord";

    /**
     * Gateway intents 位。
     *
     * <p>GUILD_MESSAGES(1<<9) | DIRECT_MESSAGES(1<<12) | MESSAGE_CONTENT(1<<15)。
     * 缺任一位都会出问题：没有 GUILD_MESSAGES 收不到群消息，
     * 没有 MESSAGE_CONTENT 拿不到正文（只拿到 embed）。
     */
    public static final int expectedIntents = (1 << 9) | (1 << 12) | (1 << 15);

    /** 消息回调。 */
    public interface MessageListener {
        void onMessage(boolean isGroup, String channelId, String userId,
                       String senderName, String text);

        void onState(boolean connected, String reason);
    }

    private final DiscordApi api;
    private final MessageListener listener;
    private final String token;
    /** 只处理这些服务器（guild）id；空 = 全部。 */
    private final List<String> allowedGuilds;
    /** 私聊消息是否处理。 */
    private final boolean receivePrivate;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    /** Gateway 序列号（-1 = 还没收到任何事件，心跳 d 应发 null）。 */
    private volatile int seq = -1;
    /** session_id（用于 resume）。 */
    private volatile String sessionId = "";
    /** resume 地址。 */
    private volatile String resumeUrl = "";
    /** 心跳间隔（毫秒）。 */
    private volatile long heartbeatInterval = 41250;
    /** 当前 WS。 */
    private volatile WebSocket socket;
    /** bot id。 */
    private volatile String botId = "";
    /** 本次连接是否为 resume（决定收到 HELLO 后发 IDENTIFY 还是 RESUME）。 */
    private volatile boolean isResume;

    /** 最近一次 HEARTBEAT_ACK 时间（假死检测：一个周期 + 宽限内没 ack 就重连）。 */
    private volatile long lastAckAt = 0;

    public DiscordGateway(DiscordApi api, String token, MessageListener listener,
                          List<String> allowedGuilds, boolean receivePrivate) {
        this.api = api;
        this.token = token;
        this.listener = listener;
        this.allowedGuilds = allowedGuilds == null ? List.of() : allowedGuilds;
        this.receivePrivate = receivePrivate;
    }

    @Override
    public String platform() {
        return PLATFORM;
    }

    @Override
    public String type() {
        return "discord";
    }

    @Override
    public boolean isConnected() {
        return connected.get();
    }

    @Override
    public boolean supportsMemberList() {
        return true;
    }

    public boolean memberRole(String guild,String user,String role,boolean add) {
        return api.memberRole(guild,user,role,add);
    }
    public boolean sendChart(String id, byte[] png) { return api.sendChart(id, png); }

    @Override
    public void sendGroupMessage(String groupId, List<Segment> segments) {
        sendText(groupId, segments);
    }

    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {
        sendText(userId, segments);
    }

    /** 发文本（DC 不支持富文本段，降级为纯文本）。 */
    private void sendText(String channelId, List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            if ("text".equals(s.type)) {
                sb.append(s.getText());
            } else if ("at".equals(s.type)) {
                sb.append("<@").append(s.getTarget()).append(">");
            } else if ("image".equals(s.type)) {
                sb.append("[图片]");
            } else if ("face".equals(s.type)) {
                sb.append("[表情]");
            }
        }
        if (sb.length() == 0) {
            return;
        }
        // DC 单条消息上限 2000 字符，超了截断（避免整条发送失败）
        String content = sb.toString();
        if (content.length() > 2000) {
            content = content.substring(0, 1997) + "...";
        }
        if (!api.sendMessage(channelId, content)) {
            throw new ChatGatewayException("DC 发送失败: channel=" + channelId);
        }
    }

    @Override
    public List<String> getGroupMemberList(String groupId) {
        return api.listChannelMembers(groupId);
    }

    @Override
    public boolean setGroupCard(String groupId, String userId, String card) {
        // DC 没有「群名片」概念（只有服务器成员昵称，需 Manage Nicknames 权限）
        throw new UnsupportedOperationException("Discord 不支持修改群名片");
    }

    @Override
    public String getSelfId() {
        return botId;
    }

    /** 启动连接线程。 */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(this::runForever, "KeleServerLink-Discord");
        t.setDaemon(true);
        t.start();
    }

    /** 停止连接。 */
    public void stop() {
        running.set(false);
        connected.set(false);
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "stop");
            } catch (Exception ignored) {
                // 关闭失败无所谓，线程会退出
            }
        }
    }

    /** 连接循环（断线重连 + resume）。 */
    private void runForever() {
        fetchMe();
        while (running.get()) {
            try {
                connectOnce();
            } catch (Exception e) {
                if (running.get()) {
                    LOGGER.warn("[DC] 连接异常: {}", e.toString());
                }
            }
            if (!running.get()) {
                break;
            }
            connected.set(false);
            listener.onState(false, "连接断开");
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 取 bot 身份。 */
    private void fetchMe() {
        JsonObject me = api.getMe();
        if (me != null && me.has("id")) {
            botId = me.get("id").getAsString();
            LOGGER.info("[DC] bot 身份: {} (id={})", me.get("username").getAsString(), botId);
        } else {
            // token 无效 / 网络不通 —— 记警告（连接循环会重试）
            LOGGER.warn("[DC] 无法获取 bot 身份（token 无效或网络不通）");
        }
    }

    /** 建立一次 WS 连接。 */
    private void connectOnce() throws Exception {
        String url = resumeUrl;
        boolean resuming = false;
        if (url == null || url.isEmpty()) {
            url = fetchGatewayUrl();
            resuming = false;
        } else {
            resuming = true;
        }
        final String finalUrl = url;
        isResume = resuming;
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        CompletableFuture<Void> closed = new CompletableFuture<>();
        WebSocket ws = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .buildAsync(URI.create(finalUrl), new WebSocket.Listener() {
                    private final StringBuilder buffer = new StringBuilder();

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        LOGGER.info("[DC] WS 已连接（{}）", isResume ? "resume" : "new");
                        socket = webSocket;
                        webSocket.request(1);
                    }

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        buffer.append(data);
                        if (last) {
                            String payload = buffer.toString();
                            buffer.setLength(0);
                            try {
                                handlePayload(payload);
                            } catch (Exception e) {
                                LOGGER.warn("[DC] 消息处理异常: {}", e.toString());
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        closed.complete(null);
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        LOGGER.warn("[DC] WS 错误: {}", error.toString());
                        closed.complete(null);
                    }
                }).join();
        this.socket = ws;
        // 等关闭
        closed.get();
    }

    /** 取 Gateway WS 地址。 */
    private String fetchGatewayUrl() {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
            HttpRequest req = HttpRequest.newBuilder(
                            URI.create(DiscordApi.API_BASE + "/gateway/bot"))
                    .header("Authorization", "Bot " + token)
                    .header("User-Agent", "keleserverlink/1.0.4")
                    .GET().build();
            var resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonObject o = com.google.gson.JsonParser.parseString(resp.body()).getAsJsonObject();
            String u = o.get("url").getAsString();
            return u + "/?v=10&encoding=json";
        } catch (Exception e) {
            throw new IllegalStateException("无法获取 Discord Gateway 地址: " + e, e);
        }
    }

    /** 处理一个 Gateway payload。 */
    private void handlePayload(String payload) {
        JsonObject msg = com.google.gson.JsonParser.parseString(payload).getAsJsonObject();
        int op = msg.has("op") ? msg.get("op").getAsInt() : -1;
        JsonElement d = msg.get("d");
        switch (op) {
            case 0: // DISPATCH（op 0 是事件下发，在下方按 t 统一处理）
                break;
            case 10: {
                // HELLO（官方 op 表：10=Hello，含 heartbeat_interval；
                // IDENTIFY/RESUME 必须在收到它之后发，否则服务器超时断开）
                if (d != null && d.isJsonObject()) {
                    JsonObject o = d.getAsJsonObject();
                    if (o.has("heartbeat_interval")) {
                        heartbeatInterval = o.get("heartbeat_interval").getAsLong();
                    }
                    startHeartbeat();
                    // 收到 HELLO 后必须立刻 IDENTIFY（op 2），否则服务器会断开
                    if (isResume && !sessionId.isEmpty()) {
                        sendResume();
                    } else {
                        sendIdentify();
                    }
                }
                break;
            }
            case 1: // HEARTBEAT —— 服务端要求立即心跳
                sendHeartbeat();
                break;
            case 2: // IDENTIFY
                break;
            case 7: // RECONNECT —— 服务端要求断开并 resume（保留会话，别丢）
                closeSocket();
                break;
            case 9: { // INVALID_SESSION —— d=true 可 resume；false 只能重新 identify
                boolean resumable = d != null && d.isJsonPrimitive() && d.getAsBoolean();
                if (!resumable) {
                    resumeUrl = "";
                    sessionId = "";
                }
                closeSocket();
                break;
            }
            case 11: // HEARTBEAT_ACK —— 连接存活的证据（配合假死检测）
                lastAckAt = System.currentTimeMillis();
                break;
            default:
                break;
        }
        if (msg.has("s") && !msg.get("s").isJsonNull()) {
            seq = msg.get("s").getAsInt();
        }
        String type = msg.has("t") ? msg.get("t").getAsString() : "";
        if ("READY".equals(type) || "RESUMED".equals(type)) {
            // resume 成功后服务端发的是 RESUMED（d 里没有 session_id，别读它）
            if ("READY".equals(type) && d != null && d.isJsonObject()) {
                JsonObject o = d.getAsJsonObject();
                if (o.has("session_id")) {
                    sessionId = o.get("session_id").getAsString();
                }
                if (o.has("resume_gateway_url")) {
                    resumeUrl = o.get("resume_gateway_url").getAsString() + "/?v=10&encoding=json";
                }
            }
            connected.set(true);
            lastAckAt = System.currentTimeMillis();
            listener.onState(true, "");
            LOGGER.info("[DC] 已就绪（{}，session={}）", type, sessionId);
            return;
        }
        if ("MESSAGE_CREATE".equals(type) && d != null && d.isJsonObject()) {
            handleMessageCreate(d.getAsJsonObject());
        }
    }

    /** 启动心跳线程。 */
    private void startHeartbeat() {
        Thread t = new Thread(() -> {
            // 首次心跳等一个间隔 + 随机 jitter（官方建议 0~1 倍间隔内随机）
            long jitter = (long) (heartbeatInterval * Math.random());
            try {
                Thread.sleep(heartbeatInterval + jitter);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            while (running.get() && connected.get()) {
                // 假死检测：上次心跳后一个周期 + 宽限还没收到 ACK → 断开重连
                if (lastAckAt > 0
                        && System.currentTimeMillis() - lastAckAt > heartbeatInterval + 10000) {
                    LOGGER.warn("[DC] 心跳 ACK 超时，断开重连（resume）");
                    closeSocket();
                    return;
                }
                sendHeartbeat();
                try {
                    Thread.sleep(heartbeatInterval);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "KeleServerLink-Discord-HB");
        t.setDaemon(true);
        t.start();
    }

    /** 发一次心跳。 */
    private void sendHeartbeat() {
        WebSocket ws = socket;
        if (ws == null) {
            return;
        }
        try {
            // 没收到过任何事件时 d 必须是 null（官方规范）
            ws.sendText("{\"op\":1,\"d\":" + (seq < 0 ? "null" : String.valueOf(seq)) + "}", true);
        } catch (Exception e) {
            LOGGER.warn("[DC] 心跳发送失败: {}", e.toString());
        }
    }

    /**
     * 发送 IDENTIFY（op 2）。
     *
     * <p>Discord 要求 identify 的 intents 位。默认 intents=0（不订阅任何
     * 事件）时**收不到 MESSAGE_CREATE** —— 必须至少要
     * GUILD_MESSAGES(1<<9) | DIRECT_MESSAGES(1<<12)。
     */
    private void sendIdentify() {
        WebSocket ws = socket;
        if (ws == null) {
            return;
        }
        // GUILD_MESSAGES | DIRECT_MESSAGES | MESSAGE_CONTENT
        int intents = expectedIntents;
        JsonObject identify = new JsonObject();
        identify.addProperty("token", token);
        identify.addProperty("intents", intents);
        JsonObject props = new JsonObject();
        props.addProperty("os", "linux");
        props.addProperty("browser", "keleserverlink");
        props.addProperty("device", "keleserverlink");
        identify.add("properties", props);
        try {
            // 官方格式：op 2 的 d 直接就是 {token,intents,properties}，不能再包一层
            ws.sendText("{\"op\":2,\"d\":" + identify + "}", true);
            LOGGER.info("[DC] 已发送 IDENTIFY（intents={}）", intents);
        } catch (Exception e) {
            LOGGER.warn("[DC] IDENTIFY 发送失败: {}", e.toString());
        }
    }

    /** 发送 RESUME（op 6）。 */
    private void sendResume() {
        WebSocket ws = socket;
        if (ws == null) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("token", token);
        data.addProperty("session_id", sessionId);
        data.addProperty("seq", seq);
        try {
            ws.sendText("{\"op\":6,\"d\":" + data + "}", true);
            LOGGER.info("[DC] 已发送 RESUME（session={}）", sessionId);
        } catch (Exception e) {
            LOGGER.warn("[DC] RESUME 发送失败: {}", e.toString());
        }
    }

    /** 关闭当前 socket（触发 runForever 重连；session/resume 信息保留）。 */
    private void closeSocket() {
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "reconnect");
            } catch (Exception ignored) {
                // socket 可能已断，关不上无所谓
            }
        }
    }

    /** 处理 MESSAGE_CREATE。 */
    private void handleMessageCreate(JsonObject msg) {
        if (msg.has("author") && msg.getAsJsonObject("author").has("bot")) {
            boolean isBot = msg.getAsJsonObject("author").get("bot").getAsBoolean();
            if (isBot) {
                return;
            }
        }
        if (!botId.isEmpty() && msg.has("author")
                && botId.equals(msg.getAsJsonObject("author").get("id").getAsString())) {
            return;
        }
        String channelId = msg.has("channel_id") ? msg.get("channel_id").getAsString() : "";
        String content = msg.has("content") ? msg.get("content").getAsString() : "";
        if (channelId.isEmpty()) {
            return;
        }
        // 群 = 服务器频道；私聊 = DM 频道（DM 消息没有 guild_id 字段）
        boolean isGroup = msg.has("guild_id");
        if (!isGroup && !receivePrivate) {
            return;
        }
        if (isGroup && !allowedGuilds.isEmpty() && msg.has("guild_id")) {
            String guildId = msg.get("guild_id").getAsString();
            if (!allowedGuilds.contains(guildId)) {
                return;
            }
        }
        if (content.isEmpty()) {
            return;
        }
        JsonObject author = msg.has("author") ? msg.getAsJsonObject("author") : null;
        String userId = author != null && author.has("id") ? author.get("id").getAsString() : "";
        String senderName = displayName(author);
        listener.onMessage(isGroup, channelId, userId, senderName, content);
    }

    /** 用户显示名。 */
    private String displayName(JsonObject author) {
        if (author == null) {
            return "";
        }
        String global = author.has("global_name") ? author.get("global_name").getAsString() : "";
        String user = author.has("username") ? author.get("username").getAsString() : "";
        if (!global.isEmpty()) {
            return global;
        }
        return user;
    }
}
