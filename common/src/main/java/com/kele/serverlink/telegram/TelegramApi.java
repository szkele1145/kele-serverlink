package com.kele.serverlink.telegram;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kele.serverlink.util.KeleFileLog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Telegram Bot API 最小客户端（纯 JDK，无三方依赖）。
 *
 * <p>只用两个接口：
 * <ul>
 *   <li>{@code getUpdates} —— long polling 收消息</li>
 *   <li>{@code sendMessage} —— 发消息</li>
 * </ul>
 *
 * <p><b>为什么 long polling 而不是 webhook</b>：mod 跑在玩家服务器上，
 * 没法让用户把公网地址指向自己（还要 HTTPS 证书）。long polling 只需出网，
 * 任何网络环境都能用。
 */
public final class TelegramApi {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Telegram");

    /** Bot API 根地址。 */
    public static final String API_BASE = "https://api.telegram.org";

    private final String token;
    private final HttpClient http;
    /** 代理设置（格式 http://host:port，留空 = 直连）。 */
    private final String proxy;

    public boolean sendChart(String id, byte[] png) {
        return com.kele.serverlink.system.ChartUpload.send(http, API_BASE + "/bot" + token + "/sendPhoto", id, null, png);
    }

    public TelegramApi(String token, String proxy) {
        this.token = token;
        this.proxy = proxy == null ? "" : proxy.trim();
        HttpClient.Builder b = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (!this.proxy.isEmpty()) {
            try {
                java.net.URI pu = java.net.URI.create(
                        this.proxy.contains("://") ? this.proxy : "http://" + this.proxy);
                int port = pu.getPort() > 0 ? pu.getPort() : 80;
                String host = pu.getHost();
                if (host != null && !host.isEmpty()) {
                    b.proxy(java.net.ProxySelector.of(
                            new java.net.InetSocketAddress(host, port)));
                }
            } catch (Exception e) {
                LOGGER.warn("[TG] 代理地址无法解析，改用直连: {}", this.proxy);
            }
        }
        this.http = b.build();
    }

    /** 调一个 Bot API 方法，返回 {@code result} 字段（失败返回 null）。 */
    public JsonElement call(String method, JsonObject body) {
        try {
            String url = API_BASE + "/bot" + token + "/" + method;
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json");
            if (body != null && body.size() > 0) {
                rb.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            } else {
                rb.GET();
            }
            HttpResponse<String> resp = http.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
            if (!root.has("ok") || !root.get("ok").getAsBoolean()) {
                LOGGER.warn("[TG] API {} 调用失败: {}", method, root.toString());
                return null;
            }
            return root.get("result");
        } catch (Exception e) {
            LOGGER.warn("[TG] API {} 调用异常: {}", method, e.toString());
            return null;
        }
    }

    /**
     * 长轮询获取更新。
     *
     * @param offset  上次 update_id + 1（确认消费）
     * @param timeout 服务端挂起秒数（最长 50）
     * @return 更新数组；<b>调用失败返回 null</b>（与「没有新消息」的空数组
     *         区分开 —— 否则网络不通时会被误判成「已连接」）
     */
    public JsonArray getUpdates(long offset, int timeout) {
        JsonObject body = new JsonObject();
        body.addProperty("offset", offset);
        body.addProperty("timeout", timeout);
        body.addProperty("allowed_updates", "[\"message\",\"edited_message\"]");
        JsonElement res = call("getUpdates", body);
        if (res == null || !res.isJsonArray()) {
            return null;
        }
        return res.getAsJsonArray();
    }

    /**
     * 发送文本消息。
     *
     * @param chatId  会话 id（群为负数，私聊为正数）
     * @param text   文本
     * @return 是否成功
     */
    public boolean sendMessage(String chatId, String text) {
        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId);
        body.addProperty("text", text);
        // Bot API 7.0 起 disable_web_page_preview 已废弃，改用 link_preview_options
        JsonObject lpo = new JsonObject();
        lpo.addProperty("is_disabled", true);
        body.add("link_preview_options", lpo);
        JsonElement res = call("sendMessage", body);
        return res != null;
    }

    /** 取 bot 自身信息（含 id、用户名）。 */
    public JsonObject getMe() {
        JsonElement res = call("getMe", null);
        return res != null && res.isJsonObject() ? res.getAsJsonObject() : null;
    }
}
