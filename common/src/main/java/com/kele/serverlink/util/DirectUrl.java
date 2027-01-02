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
        if (url == null || url.isEmpty() || !isHttps(url)) {
            // 只解析 HTTPS 直链，避免被诱导请求内网/明文地址。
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
            if (code == 301 || code == 302 || code == 303
                    || code == 307 || code == 308) {
                String loc = resp.headers().firstValue("location").orElse("");
                if (!loc.isEmpty()) {
                    // Location 可能是相对地址，必须相对原 URL 解析；
                    // 解析后仍须是 HTTPS。日志只记主机，签名直链不落盘。
                    String resolved = URI.create(url).resolve(loc).toString();
                    if (isHttps(resolved)) {
                        LOGGER.info("[直链] 已解析跳转（{} -> {}）",
                                code, URI.create(resolved).getHost());
                        return resolved;
                    }
                }
            }
            // 200 说明本来就是直链（或对方不跳转）
            return url;
        } catch (Exception e) {
            LOGGER.debug("[直链] 解析失败，沿用原 URL：{}", e.toString());
            return url;
        }
    }

    /**
     * 生成「依次尝试」的候选 URL 列表。
     *
     * <p>顺序：302 直链 → 原始地址 → 各加速镜像。GitHub 在国内不稳定，
     * 单一路径失败很常见，多试几个总能成（实测 ghproxy.net / gh-proxy.com
     * 目前可用）。
     *
     * <p>镜像用法：{@code 前缀 + 原始 URL}（gh-proxy 系列的标准格式）。
     *
     * @param url       原始下载地址
     * @param mirrorCsv 逗号/分号/空白分隔的镜像前缀，可为空
     * @return 去重后的候选列表（至少含原始地址）
     */
    public static java.util.List<String> candidates(String url, String mirrorCsv) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (url == null || url.isEmpty()) {
            return out;
        }
        String direct = resolve(url);
        if (direct != null && !direct.isEmpty() && !direct.equals(url)) {
            out.add(direct);
        }
        if (!out.contains(url)) {
            out.add(url);
        }
        if (mirrorCsv != null && !mirrorCsv.isEmpty()) {
            for (String prefix : mirrorCsv.split("[,;\\s]+")) {
                if (prefix == null || prefix.isEmpty() || !isHttps(prefix)) {
                    continue;
                }
                String fixed = prefix.endsWith("/") ? prefix : prefix + "/";
                String candidate = fixed + url;
                if (!out.contains(candidate)) {
                    out.add(candidate);
                }
            }
        }
        return out;
    }

    private static boolean isHttps(String url) {
        try {
            URI uri = URI.create(url.trim());
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isEmpty()
                    && uri.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }
}
