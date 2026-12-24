package com.kele.serverlink.discord;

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
 * Discord REST API 最小客户端（纯 JDK）。
 *
 * <p>只用到：
 * <ul>
 *   <li>{@code GET /users/@me} —— 取 bot 身份与默认前缀</li>
 *   <li>{@code POST /channels/{id}/messages} —— 发消息</li>
 * </ul>
 */
public final class DiscordApi {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Discord");

    /** REST 根地址。 */
    public static final String API_BASE = "https://discord.com/api/v10";

    private final String token;
    private final HttpClient http;

    public DiscordApi(String token, String proxy) {
        this.token = token;
        HttpClient.Builder b = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (proxy != null && !proxy.trim().isEmpty()) {
            try {
                java.net.URI pu = java.net.URI.create(
                        proxy.contains("://") ? proxy.trim() : "http://" + proxy.trim());
                int port = pu.getPort() > 0 ? pu.getPort() : 80;
                String host = pu.getHost();
                if (host != null && !host.isEmpty()) {
                    b.proxy(java.net.ProxySelector.of(
                            new java.net.InetSocketAddress(host, port)));
                }
            } catch (Exception e) {
                LOGGER.warn("[DC] 代理地址无法解析，改用直连: {}", proxy);
            }
        }
        this.http = b.build();
    }

    /** 调一个 REST 接口，返回解析后的 JSON（失败返回 null）。 */
    private JsonElement request(String method, String path, JsonObject body) {
        try {
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(API_BASE + path))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bot " + token)
                    .header("User-Agent", "keleserverlink/1.0.4 (https://github.com/szkele1145/kele-serverlink)");
            if (body != null && body.size() > 0) {
                rb.header("Content-Type", "application/json");
                rb.method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            } else {
                rb.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> resp = http.send(rb.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 300) {
                LOGGER.warn("[DC] REST {} {} 失败: {} {}", method, path,
                        resp.statusCode(), resp.body());
                return null;
            }
            if (resp.body() == null || resp.body().isEmpty()) {
                return null;
            }
            return JsonParser.parseString(resp.body());
        } catch (Exception e) {
            LOGGER.warn("[DC] REST {} {} 异常: {}", method, path, e.toString());
            return null;
        }
    }

    /** 取 bot 自身信息。 */
    public JsonObject getMe() {
        JsonElement e = request("GET", "/users/@me", null);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    /**
     * 发消息到频道。
     *
     * @param channelId 频道 id
     * @param content   文本内容
     * @return 是否成功
     */
    public boolean sendMessage(String channelId, String content) {
        JsonObject body = new JsonObject();
        body.addProperty("content", content);
        JsonElement e = request("POST", "/channels/" + channelId + "/messages", body);
        return e != null;
    }

    /** 取频道成员列表（需 bot 有权限，返回 id 字符串列表）。 */
    public java.util.List<String> listChannelMembers(String channelId) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String path = "/channels/" + channelId + "/members?limit=1000";
        JsonElement e = request("GET", path, null);
        if (e != null && e.isJsonArray()) {
            for (JsonElement item : e.getAsJsonArray()) {
                if (item.isJsonObject()) {
                    JsonObject m = item.getAsJsonObject();
                    JsonObject user = m.has("user") ? m.getAsJsonObject("user") : m;
                    if (user.has("id")) {
                        out.add(user.get("id").getAsString());
                    }
                }
            }
        }
        return out;
    }
}
