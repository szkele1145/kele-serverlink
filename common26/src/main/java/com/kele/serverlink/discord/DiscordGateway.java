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
import java.util.concurrent.atomic.AtomicInteger;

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
    /** start/stop 串行化：stop 必须 join 旧线程后才允许再次 start（防双连接）。 */
    private final Object lifecycleLock = new Object();
    private volatile Thread workerThread;
    private volatile Thread heartbeatThread;
    /** 心跳代数：每次新连接/停止递增，旧心跳线程醒来发现过期即退役。 */
    private final AtomicInteger heartbeatGeneration = new AtomicInteger(0);
    /** 连接代数：旧 socket 的迟到回调（onText/onClose）不得污染新连接。 */
    private final AtomicInteger connectionGeneration = new AtomicInteger(0);
    /** 最近一次 WS 关闭码（0 = 无/异常断开），runForever 据此判致命码。 */
    private volatile int lastCloseCode = 0;
    /** 致命错误（token 失效/intents 无权限等）：停重试，等人工修配置后重启。 */
    private volatile boolean fatalError = false;
    /** userId -> DM channelId 缓存（私聊发送不能把 userId 当 channelId）。 */
    private final java.util.Map<String, String> dmChannelByUser =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** channelId -> guildId 缓存（成员列表要 guild id，入站消息带 guild_id）。 */
    private final java.util.Map<String, String> guildByChannel =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 不可重试的关闭码：重连必然再被拒，只会刷 IDENTIFY 触发限流/重置 token。 */
    private static boolean isFatalCloseCode(int code) {
        // 4004 鉴权失败 / 4010 无效 shard / 4011 需分片 / 4012 无效版本 /
        // 4013 无效 intents / 4014 intents 无权限（需去开发者后台开通）
        return code == 4004 || code == 4010 || code == 4011
                || code == 4012 || code == 4013 || code == 4014;
    }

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
        // 私聊必须先建 DM 频道：把 userId 当 channelId 发必 404
        String channelId = dmChannelByUser.get(userId);
        if (channelId == null) {
            channelId = api.createDmChannel(userId);
            if (channelId == null || channelId.isEmpty()) {
                throw new ChatGatewayException("DC 私聊失败：无法创建 DM 频道 user=" + userId);
            }
            dmChannelByUser.put(userId, channelId);
        }
        sendText(channelId, segments);
    }

    /** 发文本（DC 不支持富文本段，降级为纯文本）。 */
    private void sendText(String channelId, List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        // 只有显式 at 段进 allowed_mentions 白名单；转发文本里的
        // @everyone/@here/<@id> 一律不 ping（见 DiscordApi.sendMessage）
        java.util.List<String> mentionIds = new java.util.ArrayList<>();
        for (Segment s : segments) {
            if ("text".equals(s.type)) {
                sb.append(s.getText());
            } else if ("at".equals(s.type)) {
                sb.append("<@").append(s.getTarget()).append(">");
                mentionIds.add(s.getTarget());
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
        if (!api.sendMessage(channelId, content, mentionIds)) {
            throw new ChatGatewayException("DC 发送失败: channel=" + channelId);
        }
    }

    @Override
    public List<String> getGroupMemberList(String groupId) {
        // 语义澄清：上层传的是会话 id（channel id），而成员列表端点要
        // guild id —— 两者不能混用（把 channel id 塞进 /guilds/{id}/members
        // 必 404）。先查入站消息缓存的 channel->guild，再问 REST；
        // 都查不到就返回空列表降级，绝不拿 channel id 冒充 guild id。
        String guildId = guildByChannel.get(groupId);
        if (guildId == null) {
            guildId = api.getChannelGuildId(groupId);
            if (guildId != null) {
                guildByChannel.put(groupId, guildId);
            }
        }
        if (guildId == null) {
            return List.of();
        }
        return api.listGuildMembers(guildId);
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

    /** 启动连接线程（幂等；旧线程未退出时先 join，防双连接）。 */
    public void start() {
        synchronized (lifecycleLock) {
            if (running.get()) {
                return;
            }
            joinThread(workerThread, 10_000);
            if (workerThread != null && workerThread.isAlive()) {
                LOGGER.warn("[DC] 旧连接线程尚未退出，拒绝重复 start（防双连接）");
                return;
            }
            fatalError = false;
            running.set(true);
            Thread t = new Thread(this::runForever, "KeleServerLink-Discord");
            t.setDaemon(true);
            workerThread = t;
            t.start();
        }
    }

    /** 停止连接并 join 连接/心跳线程（返回后可安全立即 start）。 */
    public void stop() {
        synchronized (lifecycleLock) {
            running.set(false);
            connected.set(false);
            heartbeatGeneration.incrementAndGet();
            connectionGeneration.incrementAndGet();
            Thread hb = heartbeatThread;
            if (hb != null) {
                hb.interrupt();
            }
            WebSocket ws = socket;
            socket = null;
            if (ws != null) {
                try {
                    // 主动停止用 1000（放弃会话）；resume 意图才用 4000
                    ws.sendClose(WebSocket.NORMAL_CLOSURE, "stop");
                } catch (Exception ignored) {
                    // 关闭失败无所谓，下面 interrupt+join 兜底
                }
            }
            Thread worker = workerThread;
            if (worker != null && worker != Thread.currentThread()) {
                worker.interrupt();
                joinThread(worker, 10_000);
                if (worker.isAlive()) {
                    LOGGER.warn("[DC] 连接线程 10s 内未退出（可能卡在握手），"
                            + "下次 start 会再 join 并拒绝双开");
                }
            }
            joinThread(hb, 2_000);
        }
    }

    private static void joinThread(Thread t, long millis) {
        if (t == null || t == Thread.currentThread()) {
            return;
        }
        try {
            t.join(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 连接循环（断线重连 + resume；致命码停重试，其余指数退避）。 */
    private void runForever() {
        fetchMe();
        long backoffMs = 5_000;
        while (running.get()) {
            long connectStart = System.currentTimeMillis();
            lastCloseCode = 0;
            try {
                connectOnce();
            } catch (Exception e) {
                if (running.get()) {
                    LOGGER.warn("[DC] 连接异常: {}", e.toString());
                }
            }
            connected.set(false);
            if (!running.get()) {
                break;
            }
            if (fatalError || isFatalCloseCode(lastCloseCode)) {
                // token 失效/intents 无权限等：每 5 秒无限 IDENTIFY 一天
                // 1.7 万次，可能被限流甚至重置 token。停重试等人工处理。
                LOGGER.error("[DC] 致命错误（closeCode={}），停止重连，"
                        + "请检查 token 与 intents 权限后重启", lastCloseCode);
                running.set(false);
                listener.onState(false, "致命错误 closeCode=" + lastCloseCode);
                break;
            }
            // 只有稳定连接过（>=60s）才重置退避；秒断的连接退避持续翻倍，
            // 否则服务端秒关时会以 5s 间隔无限刷 IDENTIFY
            if (System.currentTimeMillis() - connectStart >= 60_000) {
                backoffMs = 5_000;
            }
            listener.onState(false, "连接断开");
            long sleepMs = backoffMs + (long) (Math.random() * 1000);
            LOGGER.info("[DC] {}ms 后重连", sleepMs);
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
            backoffMs = Math.min(backoffMs * 2, 300_000);
        }
    }

    /** 取 bot 身份。 */
    private void fetchMe() {
        JsonObject me = api.getMe();
        if (me != null && me.has("id") && me.get("id").isJsonPrimitive()) {
            botId = me.get("id").getAsString();
            String name = me.has("username") && me.get("username").isJsonPrimitive()
                    ? me.get("username").getAsString() : "";
            LOGGER.info("[DC] bot 身份: {} (id={})", name, botId);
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
        final int gen = connectionGeneration.incrementAndGet();
        heartbeatGeneration.incrementAndGet(); // 退役上一条连接的心跳线程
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
                        if (gen != connectionGeneration.get() || !running.get()) {
                            try { webSocket.abort(); } catch (Exception ignored) { }
                            return;
                        }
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
                            if (gen == connectionGeneration.get()) {
                                try {
                                    handlePayload(payload);
                                } catch (Exception e) {
                                    LOGGER.warn("[DC] 消息处理异常: {}", e.toString());
                                }
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        if (gen == connectionGeneration.get()) {
                            lastCloseCode = statusCode;
                            connected.set(false);
                            LOGGER.info("[DC] WS 关闭 code={} reason={}", statusCode, reason);
                            if (statusCode == 4007 || statusCode == 4009) {
                                // 无效 seq / 会话超时：旧会话不可 resume，清掉走 IDENTIFY
                                sessionId = "";
                                resumeUrl = "";
                                seq = -1;
                            }
                        }
                        closed.complete(null);
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        LOGGER.warn("[DC] WS 错误: {}", error.toString());
                        if (gen == connectionGeneration.get()) {
                            connected.set(false);
                        }
                        closed.complete(null);
                    }
                }).join();
        if (!running.get() || gen != connectionGeneration.get()) {
            try { ws.abort(); } catch (Exception ignored) { }
            return;
        }
        this.socket = ws;
        // 等关闭（stop 会 interrupt 本线程 + 关 socket，双路唤醒）
        try {
            closed.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            try { ws.abort(); } catch (Exception ignored) { }
            throw ie;
        } finally {
            heartbeatGeneration.incrementAndGet();
            if (socket == ws) {
                socket = null;
            }
            connected.set(false);
        }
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
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                // token 无效：重试必然再失败，标记致命停重试
                fatalError = true;
                throw new IllegalStateException(
                        "Discord token 无效（HTTP " + resp.statusCode() + "），停止重连");
            }
            if (resp.statusCode() >= 300) {
                throw new IllegalStateException(
                        "获取 Discord Gateway 地址失败 HTTP " + resp.statusCode());
            }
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
                    lastAckAt = System.currentTimeMillis();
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
                closeSocketForResume();
                break;
            case 9: { // INVALID_SESSION —— d=true 可 resume；false 只能重新 identify
                boolean resumable = d != null && d.isJsonPrimitive() && d.getAsBoolean();
                if (!resumable) {
                    resumeUrl = "";
                    sessionId = "";
                    seq = -1;
                }
                closeSocketForResume();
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
        // 非 DISPATCH 帧的 t 是 JSON null，getAsString() 会抛异常 —— 必须容错
        String type = msg.has("t") && msg.get("t").isJsonPrimitive()
                ? msg.get("t").getAsString() : "";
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

    /**
     * 启动心跳线程（代数守卫：重连后旧线程自动退役，不对新 socket 发心跳）。
     *
     * <p>首次心跳延迟 = interval × jitter（jitter∈[0,1)），这是官方规范；
     * 旧公式 interval + interval×jitter 会让首次心跳晚到最多一个整周期，
     * 约 76% 概率在 41~82 秒被服务端误杀健康连接。
     */
    private void startHeartbeat() {
        final int gen = heartbeatGeneration.incrementAndGet();
        final WebSocket ws = socket;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep((long) (heartbeatInterval * Math.random()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            while (running.get() && gen == heartbeatGeneration.get()) {
                // 假死检测：一个周期 + 宽限内没收到 ACK → 断开 resume 重连
                if (lastAckAt > 0
                        && System.currentTimeMillis() - lastAckAt > heartbeatInterval + 10000) {
                    LOGGER.warn("[DC] 心跳 ACK 超时，断开重连（resume）");
                    closeSocketForResume();
                    return;
                }
                sendHeartbeat(ws);
                try {
                    Thread.sleep(heartbeatInterval);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "KeleServerLink-Discord-HB");
        t.setDaemon(true);
        heartbeatThread = t;
        t.start();
    }

    /** 发一次心跳（服务端 op1 要求时用当前 socket）。 */
    private void sendHeartbeat() {
        sendHeartbeat(socket);
    }

    private void sendHeartbeat(WebSocket ws) {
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

    /**
     * 关闭当前 socket 并保留会话供 resume。
     *
     * <p>关闭码必须用 4000：用 1000（NORMAL_CLOSURE）关连接时 Discord
     * 会作废会话，resume 必失效、期间消息全丢。4000 是官方文档里
     * 「断开但可 resume」的约定码。
     */
    private void closeSocketForResume() {
        connected.set(false);
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(4000, "reconnect");
            } catch (Exception ignored) {
                try { ws.abort(); } catch (Exception ignored2) { }
            }
        }
    }

    /** 处理 MESSAGE_CREATE。 */
    private void handleMessageCreate(JsonObject msg) {
        JsonObject authorObj = msg.has("author") && msg.get("author").isJsonObject()
                ? msg.getAsJsonObject("author") : null;
        if (authorObj != null && authorObj.has("bot")
                && authorObj.get("bot").isJsonPrimitive()
                && authorObj.get("bot").getAsBoolean()) {
            return;
        }
        if (!botId.isEmpty() && authorObj != null && authorObj.has("id")
                && authorObj.get("id").isJsonPrimitive()
                && botId.equals(authorObj.get("id").getAsString())) {
            return;
        }
        String channelId = msg.has("channel_id") && msg.get("channel_id").isJsonPrimitive()
                ? msg.get("channel_id").getAsString() : "";
        String content = msg.has("content") && msg.get("content").isJsonPrimitive()
                ? msg.get("content").getAsString() : "";
        if (channelId.isEmpty()) {
            return;
        }
        // 群 = 服务器频道；私聊 = DM 频道（DM 消息没有 guild_id 字段）
        boolean isGroup = msg.has("guild_id") && msg.get("guild_id").isJsonPrimitive();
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
        JsonObject author = authorObj;
        String userId = author != null && author.has("id")
                && author.get("id").isJsonPrimitive()
                ? author.get("id").getAsString() : "";
        // 缓存映射：群消息记 channel->guild（成员列表用），
        // 私聊记 user->DM channel（私聊回复免建频道请求）
        if (isGroup) {
            guildByChannel.put(channelId, msg.get("guild_id").getAsString());
        } else if (!userId.isEmpty()) {
            dmChannelByUser.put(userId, channelId);
        }
        String senderName = displayName(author);
        listener.onMessage(isGroup, channelId, userId, senderName, content);
    }

    /** 用户显示名。 */
    private String displayName(JsonObject author) {
        if (author == null) {
            return "";
        }
        // global_name 常为 JSON null，getAsString() 会抛异常
        String global = author.has("global_name")
                && author.get("global_name").isJsonPrimitive()
                ? author.get("global_name").getAsString() : "";
        String user = author.has("username") && author.get("username").isJsonPrimitive()
                ? author.get("username").getAsString() : "";
        if (!global.isEmpty()) {
            return global;
        }
        return user;
    }
}
