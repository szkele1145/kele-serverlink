package com.kele.serverlink.util;

import com.kele.serverlink.util.KeleFileLog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * 把「带 302 跳转的下载链接」解析成直链。
 *
 * <p><b>为什么需要</b>：QQ 官方富媒体接口（发文件到群）只接受 {@code url}，
 * 由**腾讯服务器自己去拉**。而 GitHub Release 的下载地址是 302 跳到
 * {@code release-assets.githubusercontent.com}，对方很可能不跟随跳转 →
 * 上传失败（真机表现：{@code retcode=100} 且没有原因）。
 *
 * <p>这里自己发一个 **不跟随重定向** 的请求，取出 {@code Location} 头，
 * 那个地址是带签名的直链（临时有效，约 1 小时），可以直接给官方用。
 *
 * <p>任何异常都回退原 URL —— 至少不让上层因为解析失败而直接报错。
 */
public final class DirectUrl {

    private static final KeleFileLog LOGGER = KeleFileLog.get("DirectUrl");

    private DirectUrl() {
    }

    /**
     * 解析直链。
     *
     * @param url 原始下载地址
     * @return 直链；解析不出来就原样返回
     */
    public static String resolve(String url) {
        if (url == null || url.isEmpty()) {
            return url;
        }
        try {
            HttpClient http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    // **关键**：不跟随，否则拿不到 Location
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "keleserverlink")
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            int code = resp.statusCode();
            if (code >= 300 && code < 400) {
                String loc = resp.headers().firstValue("location").orElse("");
                if (!loc.isEmpty()) {
                    LOGGER.info("[直链] 已解析 302 跳转（{} -> {}）",
                            code, loc.length() > 80 ? loc.substring(0, 80) + "…" : loc);
                    return loc;
                }
            }
            // 200 说明本来就是直链（或对方不跳转）
            return url;
        } catch (Exception e) {
            LOGGER.debug("[直链] 解析失败，沿用原 URL：{}", e.toString());
            return url;
        }
    }
}
