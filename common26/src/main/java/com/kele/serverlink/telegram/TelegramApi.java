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

    /**
     * 调一个 Bot API 方法，返回 {@code result} 字段（失败返回 null）。
     *
     * <p>429 时按响应 {@code parameters.retry_after} 等待后重试一次
     * （无视 retry_after 继续打会被延长限流）；等待可被 interrupt 打断。
     * 请求用 sendAsync + 可取消的 get，使 stop() 的 interrupt 能立即
     * 终止长轮询，而不是等满 60s 超时。
     */
    public JsonElement call(String method, JsonObject body) {
        for (int attempt = 0; attempt < 2; attempt++) {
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
                java.util.concurrent.CompletableFuture<HttpResponse<String>> future =
                        http.sendAsync(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                HttpResponse<String> resp;
                try {
                    resp = future.get();
                } catch (InterruptedException ie) {
                    future.cancel(true);
                    Thread.currentThread().interrupt();
                    return null;
                }
                JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
                if (!root.has("ok") || !root.get("ok").getAsBoolean()) {
                    long retryAfter = retryAfterSeconds(root);
                    if ((resp.statusCode() == 429 || retryAfter > 0) && attempt == 0) {
                        long waitSec = retryAfter > 0 ? retryAfter : 5;
                        LOGGER.warn("[TG] API {} 被限流(429)，{}s 后重试", method, waitSec);
                        try {
                            Thread.sleep(Math.min(waitSec, 120) * 1000L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            return null;
                        }
                        continue;
                    }
                    LOGGER.warn("[TG] API {} 调用失败: {}", method, root.toString());
                    return null;
                }
                return root.get("result");
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                LOGGER.warn("[TG] API {} 调用异常: {}", method, e.toString());
                return null;
            }
        }
        return null;
    }

    /** 解析 429 响应的 parameters.retry_after（秒），没有返回 0。 */
    private static long retryAfterSeconds(JsonObject root) {
        try {
            if (root.has("parameters") && root.get("parameters").isJsonObject()) {
                JsonObject params = root.getAsJsonObject("parameters");
                if (params.has("retry_after") && params.get("retry_after").isJsonPrimitive()) {
                    return Math.max(0, params.get("retry_after").getAsLong());
                }
            }
        } catch (Exception ignored) {
            // 结构异常按无 retry_after 处理
        }
        return 0;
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
        // allowed_updates 必须是 JSON 数组；发成字符串会被 Bot API 400 拒绝
        JsonArray allowed = new JsonArray();
        allowed.add("message");
        allowed.add("edited_message");
        body.add("allowed_updates", allowed);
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
