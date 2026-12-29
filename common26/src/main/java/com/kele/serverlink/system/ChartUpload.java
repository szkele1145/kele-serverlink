package com.kele.serverlink.system;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;

/** 复用平台客户端的代理设置，避免把令牌或图片写入日志。 */
public final class ChartUpload {
    public static boolean send(HttpClient http, String url, String id, String discordToken, byte[] png) {
        if (!id.matches("-?[0-9]+")) return false;
        String boundary = "kele-" + UUID.randomUUID();
        String part = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"";
        boolean tg = discordToken == null;
        String header = (tg ? part + "chat_id\"\r\n\r\n" + id + "\r\n" : "")
                + part + (tg ? "photo" : "files[0]") + "\"; filename=\"online.png\"\r\nContent-Type: image/png\r\n\r\n";
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (!tg) request.header("Authorization", "Bot " + discordToken);
        try {
            var response = http.send(request.POST(HttpRequest.BodyPublishers.concat(
                    HttpRequest.BodyPublishers.ofString(header), HttpRequest.BodyPublishers.ofByteArray(png),
                    HttpRequest.BodyPublishers.ofString("\r\n--"+boundary+"--\r\n"))).build(), HttpResponse.BodyHandlers.ofString());
            return response.statusCode()/100 == 2 && (!tg || response.body().matches("(?s).*\"ok\"\\s*:\\s*true.*"));
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        catch (java.io.IOException e) { return false; }
    }
}
