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

    public boolean memberRole(String guild,String user,String role,boolean add) {
        if(!guild.matches("[0-9]{15,20}") || !user.matches("[0-9]{15,20}") || !role.matches("[0-9]{15,20}") || guild.equals(role)) return false;
        var req=HttpRequest.newBuilder(URI.create(API_BASE+"/guilds/"+guild+"/members/"+user+"/roles/"+role))
                .timeout(Duration.ofSeconds(15)).header("Authorization","Bot "+token)
                .method(add?"PUT":"DELETE",HttpRequest.BodyPublishers.noBody()).build();
        try { return http.send(req,java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()==204; }
        catch(InterruptedException ex){Thread.currentThread().interrupt();return false;}
        catch(java.io.IOException ex){return false;}
    }
    public boolean sendChart(String id, byte[] png) {
        return com.kele.serverlink.system.ChartUpload.send(http, API_BASE + "/channels/" + id + "/messages", id, token, png);
    }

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
                    .header("User-Agent", "keleserverlink/1.0.5 (https://github.com/szkele1145/kele-serverlink)");
            if (body != null && body.size() > 0) {
                rb.header("Content-Type", "application/json");
                rb.method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            } else {
                rb.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> resp = http.send(rb.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            // 429 限速：按官方要求读 retry_after 等待后重试一次
            // （持续无视 429 有触发 IP 封禁的风险）
            if (resp.statusCode() == 429) {
                long waitMs = 1000;
                try {
                    JsonObject rl = JsonParser.parseString(resp.body()).getAsJsonObject();
                    if (rl.has("retry_after")) {
                        waitMs = (long) (rl.get("retry_after").getAsDouble() * 1000) + 100;
                    }
                } catch (Exception ignored) {
                    // body 不是 JSON 就用默认 1s
                }
                Thread.sleep(Math.min(waitMs, 10000));
                resp = http.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            }
            if (resp.statusCode() >= 300) {
                LOGGER.warn("[DC] REST {} {} 失败: {} {}", method, path,
                        resp.statusCode(), resp.body());
                return null;
            }
            if (resp.body() == null || resp.body().isEmpty()) {
                return null;
            }
            return JsonParser.parseString(resp.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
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
        return sendMessage(channelId, content, java.util.List.of());
    }

    /**
     * 发消息（带 allowed_mentions 白名单）。
     *
     * <p>转发内容里可能混着用户打的 {@code @everyone}/{@code @here}/
     * {@code <@&角色id>} —— 不设 allowed_mentions 时 Discord 默认会真的
     * ping 全服/全角色。这里 {@code parse: []} 关掉一切文本触发的提及，
     * 只放行调用方**显式**构造的 at 段对应的用户 id（{@code mentionUserIds}），
     * 转发文本里伪造的 {@code <@id>} 同样不会 ping。
     */
    public boolean sendMessage(String channelId, String content,
                               java.util.Collection<String> mentionUserIds) {
        JsonObject body = new JsonObject();
        body.addProperty("content", content);
        JsonObject allowed = new JsonObject();
        allowed.add("parse", new JsonArray());
        JsonArray users = new JsonArray();
        if (mentionUserIds != null) {
            for (String id : mentionUserIds) {
                if (id != null && id.matches("[0-9]{15,20}") && users.size() < 100) {
                    users.add(id);
                }
            }
        }
        if (users.size() > 0) {
            allowed.add("users", users);
        }
        body.add("allowed_mentions", allowed);
        JsonElement e = request("POST", "/channels/" + channelId + "/messages", body);
        return e != null;
    }

    /**
     * 为私聊用户创建（或取回已有的）DM 频道，返回 channel id。
     *
     * <p>Discord 发私聊**不能**把 userId 当 channelId 用
     * （{@code POST /channels/{userId}/messages} 必 404）—— 必须先
     * {@code POST /users/@me/channels {recipient_id}} 拿到 DM channel。
     * 该接口幂等：同一用户重复调用返回同一频道。
     */
    public String createDmChannel(String userId) {
        if (userId == null || !userId.matches("[0-9]{15,20}")) {
            return null;
        }
        JsonObject body = new JsonObject();
        body.addProperty("recipient_id", userId);
        JsonElement e = request("POST", "/users/@me/channels", body);
        if (e != null && e.isJsonObject() && e.getAsJsonObject().has("id")
                && !e.getAsJsonObject().get("id").isJsonNull()) {
            return e.getAsJsonObject().get("id").getAsString();
        }
        return null;
    }

    /** 查频道所属 guild id（DM 频道没有 guild_id，返回 null）。 */
    public String getChannelGuildId(String channelId) {
        if (channelId == null || !channelId.matches("[0-9]{15,20}")) {
            return null;
        }
        JsonElement e = request("GET", "/channels/" + channelId, null);
        if (e != null && e.isJsonObject() && e.getAsJsonObject().has("guild_id")
                && !e.getAsJsonObject().get("guild_id").isJsonNull()) {
            return e.getAsJsonObject().get("guild_id").getAsString();
        }
        return null;
    }

    /**
     * 取服务器（guild）成员列表（需 bot 有权限，返回 id 字符串列表）。
     *
     * <p>REST 没有「按频道拉成员」的端点 —— 正确端点是
     * {@code GET /guilds/{id}/members}（limit 上限 1000，全量拉取要用
     * after 游标分页）。另外该端点要求 Developer Portal 里开了
     * Server Members 特权 intent，没开时返回 403 → 上层按空列表降级。
     */
    /**
     * @deprecated 参数其实是 guild id 不是 channel id（历史命名误导，
     *             把 channel id 传进来必 404）。请用 {@link #listGuildMembers}。
     */
    @Deprecated
    public java.util.List<String> listChannelMembers(String guildId) {
        return listGuildMembers(guildId);
    }

    /** 取 guild 成员列表（参数是 **guild id**，不是 channel id）。 */
    public java.util.List<String> listGuildMembers(String guildId) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (guildId == null || !guildId.matches("[0-9]{15,20}")) {
            return out;
        }
        String after = "";
        for (int page = 0; page < 10; page++) {
            String path = "/guilds/" + guildId + "/members?limit=1000"
                    + (after.isEmpty() ? "" : "&after=" + after);
            JsonElement e = request("GET", path, null);
            if (e == null || !e.isJsonArray()) {
                break;
            }
            java.util.List<String> pageIds = new java.util.ArrayList<>();
            for (JsonElement item : e.getAsJsonArray()) {
                if (item.isJsonObject()) {
                    JsonObject m = item.getAsJsonObject();
                    JsonObject user = m.has("user") ? m.getAsJsonObject("user") : m;
                    if (user.has("id")) {
                        pageIds.add(user.get("id").getAsString());
                    }
                }
            }
            out.addAll(pageIds);
            if (pageIds.size() < 1000) {
                break;   // 不足一页 = 拉完了
            }
            after = pageIds.get(pageIds.size() - 1);   // 游标：最后一名成员 id
        }
        return out;
    }
}
