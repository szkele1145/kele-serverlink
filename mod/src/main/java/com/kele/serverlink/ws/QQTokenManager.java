package com.kele.serverlink.ws;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * QQ 官方开放平台 access_token 管理。
 *
 * <p>用 {@code appid + appsecret}（机器人密钥）通过
 * <a href="https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/access-token.html">
 * getAppAccessToken</a> 获取 access_token。token 有效期约 7200 秒，
 * 这里提前 5 分钟刷新。
 *
 * <p>并发语义：**单飞（single-flight）** —— 同一时刻只允许一个线程真正
 * 发起刷新请求，其余线程等待其结果。既避免并发重复刷新（浪费配额），
 * 又不会在网络请求期间**持有缓存锁**。
 */
public final class QQTokenManager {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/QQToken");

    private static final String TOKEN_URL = "https://bots.qq.com/app/getAppAccessToken";
    /** 提前 5 分钟刷新。 */
    private static final long EXPIRE_MARGIN_SECONDS = 300;

    private final String appid;
    private final String secret;
    private final HttpClient http;

    /** 缓存锁：只保护 token / expiresAtMillis 两个字段的读写。 */
    private final Object lock = new Object();
    /** 刷新锁：保证同一时刻只有一个线程在刷 token。 */
    private final Object refreshLock = new Object();

    private String token;
    private long expiresAtMillis;

    public QQTokenManager(String appid, String secret) {
        this.appid = appid == null ? "" : appid.trim();
        this.secret = secret == null ? "" : secret.trim();
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 是否已配置凭证。 */
    public boolean isConfigured() {
        return !appid.isEmpty() && !secret.isEmpty();
    }

    public String getAppid() {
        return appid;
    }

    /**
     * 强制下次重新获取。
     *
     * @param usedToken 传入「发起请求时实际使用的那枚 token」时，只作废这一枚：
     *                  若当前缓存的 token 已被其他线程刷新成更新的值，则不动它。
     */
    public void invalidate(String usedToken) {
        synchronized (lock) {
            if (usedToken != null && token != null && !usedToken.equals(token)) {
                return;
            }
            token = null;
            expiresAtMillis = 0L;
        }
    }

    /** 获取可用 access_token（过期自动刷新；网络失败重试 1 次）。 */
    public String getToken() {
        if (!isConfigured()) {
            throw new IllegalStateException(Lang.t("k.2b3c2aa951"));
        }

        // 快路径：缓存有效，直接返回（不碰刷新锁）
        synchronized (lock) {
            if (token != null && System.currentTimeMillis() < expiresAtMillis) {
                return token;
            }
        }

        // 慢路径：抢刷新权。抢不到说明别的线程正在刷 → 等它的结果。
        synchronized (refreshLock) {
            // 双重检查：等锁期间可能已被别人刷好了
            synchronized (lock) {
                if (token != null && System.currentTimeMillis() < expiresAtMillis) {
                    return token;
                }
            }

            RuntimeException lastErr = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    String[] result = fetch();
                    synchronized (lock) {
                        token = result[0];
                        long expireIn = Long.parseLong(result[1]);
                        expiresAtMillis = System.currentTimeMillis()
                                + Math.max(expireIn - EXPIRE_MARGIN_SECONDS, 60) * 1000L;
                    }
                    LOGGER.debug("[QQ官方] access_token 已刷新");
                    return result[0];
                } catch (RuntimeException e) {
                    lastErr = e;
                    // 凭证错误不重试（appid/secret 错，重试无意义）
                    if (isCredentialError(e)) {
                        break;
                    }
                    try {
                        Thread.sleep(1000L + attempt * 1000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            throw new RuntimeException(Lang.t("k.b50180da26") + lastErr, lastErr);
        }
    }

    /** 构造官方 API 需要的 Authorization 头值（{@code QQBot <token>}）。 */
    public String authHeader() {
        return "QQBot " + getToken();
    }

    /** 请求新 token。返回 {@code [token, expireInSeconds]}。 */
    private String[] fetch() {
        JsonObject body = new JsonObject();
        body.addProperty("appId", appid);
        body.addProperty("clientSecret", secret);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(TOKEN_URL))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HttpResponse<String> resp;
        try {
            resp = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(Lang.t("k.6e38d65ddc"), e);
        } catch (Exception e) {
            throw new RuntimeException(Lang.t("k.982e79d330") + e.getMessage(), e);
        }

        String text = resp.body() == null ? "" : resp.body();
        if (resp.statusCode() >= 400) {
            // 官方在 4xx 时会在响应体里给出具体原因（如 appid/secret 错误）。
            // 只报状态码会丢掉 body，排障时完全看不出是凭证错了还是接口变了。
            throw new RuntimeException(
                    Lang.t("k.1a09d6231e") + resp.statusCode() + "）: " + trim(text, 300));
        }

        JsonObject data;
        try {
            data = JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            throw new RuntimeException(Lang.t("k.c09ed89245") + trim(text, 300), e);
        }

        String t = data.has("access_token") && !data.get("access_token").isJsonNull()
                ? data.get("access_token").getAsString() : null;
        if (t == null || t.isEmpty()) {
            throw new RuntimeException(Lang.t("k.100e8c41f1") + trim(text, 300));
        }
        long expireIn = 7200L;
        try {
            if (data.has("expires_in") && !data.get("expires_in").isJsonNull()) {
                expireIn = (long) Double.parseDouble(data.get("expires_in").getAsString());
            }
        } catch (Exception ignored) {
            expireIn = 7200L;
        }
        return new String[]{t, String.valueOf(expireIn)};
    }

    /**
     * 凭证类错误（appid/secret 错、被拒）：重试必然再失败。
     *
     * <p>靠结构化状态码判断，而不是对异常文案做子串匹配 —— 后者既**漏判**
     * （官方 4xx 的中文原因不含关键词 → 白重试一次），又可能**误判**
     * （文案里恰好出现 "401" 子串，如 URL 含该数字）。
     */
    private static boolean isCredentialError(RuntimeException err) {
        int status = extractStatus(err);
        if (status > 0) {
            // 4xx（除 429 限流外）都是「请求本身有问题」，重试无意义；
            // 429 是限流，退避重试反而有意义。
            return status >= 400 && status < 500 && status != 429;
        }
        String msg = err.getMessage() == null ? "" : err.getMessage();
        String lowered = msg.toLowerCase();
        if (lowered.contains("429")) {
            return false; // 限流：退避重试有意义
        }
        if (msg.contains(Lang.t("k.997c800429")) || msg.contains(Lang.t("k.2933de9a1c")) || msg.contains(Lang.t("k.4812105688"))
                || msg.contains(Lang.t("k.b6f1633e6d"))) {
            if (!lowered.contains("timeout") && !lowered.contains("timed out")
                    && !lowered.contains("connection")) {
                return true;
            }
        }
        if (lowered.contains("unauthorized") || lowered.contains("forbidden")) {
            return true;
        }
        if (lowered.contains("invalid appid") || lowered.contains("invalid secret")) {
            return true;
        }
        if (lowered.contains("client secret")) {
            return true;
        }
        // 独立的 401/403：要求前后不是数字/字母/斜杠（避免 URL 片段命中）
        if (msg.matches(".*(?<![\\w/])(?:401|403)(?![\\w/]).*")) {
            return true;
        }
        return false;
    }

    /** 从异常消息里解析出 HTTP 状态码（我们自己拼的消息里带 "HTTP 4xx"）。 */
    private static int extractStatus(RuntimeException err) {
        String msg = err.getMessage();
        if (msg == null) {
            return -1;
        }
        int idx = msg.indexOf("HTTP ");
        if (idx < 0) {
            return -1;
        }
        String rest = msg.substring(idx + 5).trim();
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < rest.length() && Character.isDigit(rest.charAt(i)); i++) {
            digits.append(rest.charAt(i));
        }
        if (digits.length() == 0) {
            return -1;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
