package com.kele.serverlink.telegram;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kele.serverlink.gateway.ChatGateway;
import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.util.KeleFileLog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Telegram 网关实现。
 *
 * <p><b>与 QQ 的语义映射</b>：
 * <ul>
 *   <li>群 = TG 群组/超级群/频道（chat_id 均为负数，超级群与频道带
 *       -100 前缀）；私聊 = chat.type 为 "private"（chat_id 为正）。</li>
 *   <li>会话 id = chat_id 的字符串形态。</li>
 *   <li>用户 id = from.id 的字符串形态。</li>
 *   <li>显示名 = from.username / first_name + last_name。</li>
 * </ul>
 *
 * <p><b>TG 特有的处理</b>：
 * <ul>
 *   <li>群里的命令要剥掉 {@code @botusername} 后缀（TG 的 /命令@bot 形式）。</li>
 *   <li>私聊里的命令直接就是命令（TG 的 /命令 会自动 @ 机器人）。</li>
 *   <li>图片消息降级为文本描述（TG 的 photo 是数组，最简单的做法是取
 *       caption，没有 caption 就发「[图片]」）。</li>
 * </ul>
 */
public final class TelegramGateway implements ChatGateway {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Telegram");

    /** 平台标识。 */
    public static final String PLATFORM = "Telegram";

    /** 消息回调。 */
    public interface MessageListener {
        /**
         * 收到一条消息。
         *
         * @param isGroup     是否群聊
         * @param chatId      会话 id（chat_id 字符串）
         * @param userId      用户 id
         * @param senderName  显示名
         * @param text        正文（已剥离命令里的 @bot 后缀）
         */
        void onMessage(boolean isGroup, String chatId, String userId,
                       String senderName, String text);

        /** 连接状态变化。 */
        void onState(boolean connected, String reason);
    }

    private final TelegramApi api;
    private final MessageListener listener;
    /** long polling 超时（秒）。 */
    private final int pollTimeout;
    /** 私聊消息是否处理（默认关 —— 只处理群，避免私聊刷屏）。 */
    private final boolean receivePrivate;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    /** 已消费到的 update_id（下次 offset = 此值 + 1）。 */
    private final AtomicLong offset = new AtomicLong(0);
    /** bot 用户名（用于剥命令里的 @bot）。 */
    private volatile String botUsername = "";
    /** bot id。 */
    private volatile String botId = "";

    public TelegramGateway(TelegramApi api, MessageListener listener,
                           int pollTimeout, boolean receivePrivate) {
        this.api = api;
        this.listener = listener;
        this.pollTimeout = pollTimeout <= 0 ? 30 : Math.min(pollTimeout, 50);
        this.receivePrivate = receivePrivate;
    }

    @Override
    public String platform() {
        return PLATFORM;
    }

    @Override
    public String type() {
        return "telegram";
    }

    @Override
    public boolean isConnected() {
        return connected.get();
    }

    @Override
    public boolean supportsMemberList() {
        // Bot API **没有**「拉全量群成员列表」的方法（getChatMembers 不存在，
        // 只有 getChatMember / getChatMemberCount / getChatAdministrators）。
        // 明确报不支持，让上层走降级路径 —— 而不是调一个必然 404 的方法。
        return false;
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

    /** 发文本（TG 不支持富文本段，降级为纯文本）。 */
    private void sendText(String chatId, List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            if ("text".equals(s.type)) {
                sb.append(s.getText());
            } else if ("at".equals(s.type)) {
                sb.append("@").append(s.getTarget());
            } else if ("image".equals(s.type)) {
                sb.append("[图片]");
            } else if ("face".equals(s.type)) {
                sb.append("[表情]");
            }
        }
        if (sb.length() == 0) {
            return;
        }
        // TG sendMessage 上限 4096 字符，超限整条 400 → 必须分段发
        String full = sb.toString();
        for (String part : splitByLimit(full, 4096)) {
            if (!api.sendMessage(chatId, part)) {
                throw new ChatGatewayException("TG 发送失败: chat=" + chatId);
            }
        }
    }

    /** 按 sendMessage 的 4096 字符上限切段（按码点切，避免截断 emoji）。 */
    private static List<String> splitByLimit(String s, int limit) {
        if (s.codePointCount(0, s.length()) <= limit) {
            return List.of(s);
        }
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < s.length()) {
            int end = s.length();
            if (s.codePointCount(start, end) > limit) {
                end = s.offsetByCodePoints(start, limit);
                // 防御：不切在代理对中间
                while (end > start && Character.isHighSurrogate(s.charAt(end - 1))) {
                    end--;
                }
            }
            out.add(s.substring(start, end));
            start = end;
        }
        return out;
    }

    @Override
    public List<String> getGroupMemberList(String groupId) {
        // 官方没有成员列表 API（见 supportsMemberList 注释）→ 空列表降级
        return new ArrayList<>();
    }

    @Override
    public boolean setGroupCard(String groupId, String userId, String card) {
        // TG 没有「群名片」概念（只有备注名，且需要用户授权）→ 明确不支持
        throw new UnsupportedOperationException("Telegram 不支持修改群名片");
    }

    @Override
    public String getSelfId() {
        return botId;
    }

    /** 启动长轮询线程。 */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(this::pollLoop, "KeleServerLink-Telegram");
        t.setDaemon(true);
        t.start();
    }

    /** 停止长轮询线程。 */
    public void stop() {
        running.set(false);
        connected.set(false);
    }

    /** 长轮询主循环。 */
    private void pollLoop() {
        // 先取一次 bot 信息（拿 id / username）
        fetchMe();
        while (running.get()) {
            try {
                JsonArray updates = api.getUpdates(offset.get(), pollTimeout);
                if (updates == null) {
                    // **调用失败**（网络不通 / token 无效）—— 不能当成「已连接」。
                    // 早期实现返回空数组，被误判为连接成功，状态显示全错。
                    if (connected.get()) {
                        connected.set(false);
                        listener.onState(false, "轮询失败");
                    }
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    continue;
                }
                if (!connected.get()) {
                    connected.set(true);
                    listener.onState(true, "");
                    LOGGER.info("[TG] 已连接（bot=@{} id={}）", botUsername, botId);
                }
                for (JsonElement e : updates) {
                    if (!e.isJsonObject()) {
                        continue;
                    }
                    JsonObject upd = e.getAsJsonObject();
                    long uid = upd.has("update_id") ? upd.get("update_id").getAsLong() : 0L;
                    if (uid >= offset.get()) {
                        offset.set(uid + 1);
                    }
                    handleUpdate(upd);
                }
            } catch (Exception e) {
                if (running.get()) {
                    connected.set(false);
                    listener.onState(false, e.toString());
                    LOGGER.warn("[TG] 轮询异常: {}", e.toString());
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
        connected.set(false);
        listener.onState(false, "已停止");
    }

    /** 取 bot 自身信息。 */
    private void fetchMe() {
        JsonObject me = api.getMe();
        if (me != null) {
            if (me.has("id")) {
                botId = me.get("id").getAsString();
            }
            if (me.has("username")) {
                botUsername = me.get("username").getAsString();
            }
        }
    }

    /** 处理一条 update。 */
    private void handleUpdate(JsonObject upd) {
        JsonObject msg = null;
        if (upd.has("message")) {
            msg = upd.getAsJsonObject("message");
        } else if (upd.has("edited_message")) {
            // edited_message 是已知消息的**修订版**，当新消息转发会造成重复；
            // 不支持编辑语义 → 直接丢弃
            return;
        }
        if (msg == null) {
            return;
        }
        JsonObject chat = msg.has("chat") ? msg.getAsJsonObject("chat") : null;
        if (chat == null) {
            return;
        }
        String chatType = chat.has("type") ? chat.get("type").getAsString() : "";
        String chatId = chat.has("id") ? chat.get("id").getAsString() : "";
        boolean isGroup = !"private".equals(chatType);
        if (!isGroup && !receivePrivate) {
            return;
        }
        JsonObject from = msg.has("from") ? msg.getAsJsonObject("from") : null;
        String userId = from != null && from.has("id") ? from.get("id").getAsString() : "";
        if (userId.isEmpty()) {
            return;
        }
        // 自己的消息不回灌
        if (!botId.isEmpty() && botId.equals(userId)) {
            return;
        }
        String senderName = displayName(from);
        String text = extractText(msg);
        if (text == null || text.isEmpty()) {
            return;
        }
        text = stripCommandMention(text);
        if (text.trim().isEmpty()) {
            return;
        }
        listener.onMessage(isGroup, chatId, userId, senderName, text);
    }

    /** 取消息正文（含 caption 降级）。 */
    private String extractText(JsonObject msg) {
        if (msg.has("text")) {
            return msg.get("text").getAsString();
        }
        if (msg.has("caption")) {
            String cap = msg.get("caption").getAsString();
            if (msg.has("photo")) {
                return "[图片] " + cap;
            }
            if (msg.has("document")) {
                return "[文件] " + cap;
            }
            return cap;
        }
        if (msg.has("photo")) {
            return "[图片]";
        }
        if (msg.has("document")) {
            return "[文件]";
        }
        if (msg.has("sticker")) {
            return "[贴纸]";
        }
        if (msg.has("voice")) {
            return "[语音]";
        }
        return "";
    }

    /** 用户显示名。 */
    private String displayName(JsonObject from) {
        if (from == null) {
            return "";
        }
        String username = from.has("username") ? from.get("username").getAsString() : "";
        String first = from.has("first_name") ? from.get("first_name").getAsString() : "";
        String last = from.has("last_name") ? from.get("last_name").getAsString() : "";
        String full = (first + " " + last).trim();
        if (!full.isEmpty()) {
            return full;
        }
        return username;
    }

    /**
     * 剥掉命令里的 {@code @botusername} 后缀。
     *
     * <p>TG 里在群里发 {@code /status@mybot} 才是有效命令（不带 @ 会被
     * 当成普通文本）。另外 TG 的 {@code /help} 在群里其实是发给 bot 的，
     * 但正文里会保留 {@code /help@botname}。
     */
    private String stripCommandMention(String text) {
        if (botUsername.isEmpty()) {
            return text;
        }
        int at = text.indexOf('@');
        if (at < 0) {
            return text;
        }
        // 只剥第一个 @ 之后、且不含空白的用户名
        int end = at + 1;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
            end++;
        }
        String suffix = text.substring(at + 1, end);
        if (suffix.equalsIgnoreCase(botUsername)) {
            return text.substring(0, at) + text.substring(end);
        }
        return text;
    }
}
