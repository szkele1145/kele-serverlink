package com.kele.serverlink.system;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * 在线统计图上传（Discord / Telegram）。
 *
 * <p>安全边界：Discord token 只发往官方 HTTPS API 的频道消息端点，
 * Telegram 的 bot token 在 URL 里、只发往官方 HTTPS 域名 ——
 * 任意 URL 一律拒绝，避免调用方传错地址时把 token 泄露给第三方。
 * Discord 侧带 {@code allowed_mentions: {parse: []}}，图片消息
 * 绝不触发 @everyone 等 ping。
 */
public final class ChartUpload {

    /** 图片大小上限（Telegram sendPhoto 为 10MB，Discord 更高，取小者）。 */
    private static final int MAX_PNG_BYTES = 10 * 1024 * 1024;
    /** 响应体读取上限（只需判断 ok 字段）。 */
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private ChartUpload() {
    }

    public static boolean send(HttpClient http, String url, String id,
                               String discordToken, byte[] png) {
        if (http == null || url == null || id == null || png == null
                || png.length == 0 || png.length > MAX_PNG_BYTES) {
            return false;
        }
        boolean tg = discordToken == null;
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            return false;
        }
        if (!isAllowedEndpoint(uri, id, tg)) {
            return false;
        }
        if (!tg && (discordToken.isBlank() || discordToken.chars().anyMatch(
                c -> Character.isWhitespace(c) || Character.isISOControl(c)))) {
            return false;
        }
        String boundary = "kele-" + UUID.randomUUID();
        String part = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"";
        StringBuilder header = new StringBuilder();
        if (tg) {
            header.append(part).append("chat_id\"\r\n\r\n").append(id).append("\r\n");
        } else {
            // allowed_mentions 必须随消息一起发，否则默认解析可能 ping 全员。
            header.append(part).append("payload_json\"\r\n")
                    .append("Content-Type: application/json\r\n\r\n")
                    .append("{\"allowed_mentions\":{\"parse\":[]}}")
                    .append("\r\n");
        }
        header.append(part).append(tg ? "photo" : "files[0]")
                .append("\"; filename=\"online.png\"\r\n")
                .append("Content-Type: image/png\r\n\r\n");
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (!tg) {
            request.header("Authorization", "Bot " + discordToken);
        }
        try {
            var response = http.send(request.POST(HttpRequest.BodyPublishers.concat(
                    HttpRequest.BodyPublishers.ofString(header.toString()),
                    HttpRequest.BodyPublishers.ofByteArray(png),
                    HttpRequest.BodyPublishers.ofString(
                            "\r\n--" + boundary + "--\r\n"))).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            int code = response.statusCode();
            String body = readLimited(response.body());
            if (code / 100 != 2) {
                return false;
            }
            return !tg || body.matches("(?s).*\"ok\"\\s*:\\s*true.*");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static String readLimited(InputStream in) {
        if (in == null) {
            return "";
        }
        try (in) {
            byte[] buf = in.readNBytes(MAX_RESPONSE_BYTES);
            return new String(buf, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 端点白名单：
     * <ul>
     *   <li>Discord：{@code https://discord.com/api/v10/channels/{id}/messages}
     *       （及 discordapp.com 同路径）</li>
     *   <li>Telegram：{@code https://api.telegram.org/bot<token>/sendPhoto}</li>
     * </ul>
     * 带 userinfo、非 443 端口、query/fragment 的一律拒绝。
     */
    private static boolean isAllowedEndpoint(URI uri, String id, boolean tg) {
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null || uri.getUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        if (tg) {
            return id.matches("-?[0-9]+")
                    && host.equals("api.telegram.org")
                    && path.matches("/bot[0-9]+:[A-Za-z0-9_\\-]+/sendPhoto");
        }
        return id.matches("[0-9]{5,20}")
                && (host.equals("discord.com") || host.equals("discordapp.com"))
                && path.equals("/api/v10/channels/" + id + "/messages");
    }
}
