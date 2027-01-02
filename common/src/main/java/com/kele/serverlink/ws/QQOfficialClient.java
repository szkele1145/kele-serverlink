package com.kele.serverlink.ws;

import com.kele.serverlink.util.Lang;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * QQ 官方开放平台 REST API 客户端。
 *
 * <p>文档：<a href="https://bot.q.qq.com/wiki/develop/api-v2/">bot.q.qq.com</a>
 *
 * <p>要点：
 * <ul>
 *   <li>群聊发消息 {@code POST /v2/groups/{group_openid}/messages}
 *       （msg_type=0 文本 / 7 富媒体）</li>
 *   <li>单聊发消息 {@code POST /v2/users/{user_openid}/messages}</li>
 *   <li>鉴权 {@code Authorization: QQBot <access_token>}；REST 需带
 *       {@code X-Union-Appid}</li>
 *   <li>被动回复 body 中带 {@code msg_id + msg_seq} 即不受主动消息限额</li>
 * </ul>
 */
public final class QQOfficialClient {

    /** 生产环境 API 域名。 */
    public static final String API_BASE_PROD = "https://api.sgroup.qq.com";
    /**
     * 沙箱环境 API 域名。
     *
     * <p><b>未发布的机器人只能用这个</b>：官方后台「开发设置 → 沙箱配置」里
     * 指定测试群后，只有沙箱域名才会推送事件、才允许发消息。用生产域名
     * 的典型现象就是：token 能拿到、WS 能连、但收不到事件、60 秒被踢
     * （群里 @ 机器人还会提示「服务异常」）。
     */
    public static final String API_BASE_SANDBOX = "https://sandbox.api.sgroup.qq.com";

    /** 纯文本（content 字段）。 */
    public static final int MSG_TYPE_TEXT = 0;
    /** Markdown（markdown.content 字段）。 */
    public static final int MSG_TYPE_MARKDOWN = 2;
    /** 富媒体（media.file_info 字段，来自 /files 上传）。 */
    public static final int MSG_TYPE_MEDIA = 7;

    /**
     * 鉴权类错误码（官方《API 调用指南 · OpenAPI 错误码 · 公共错误码》）。
     *
     * <p>这些错误码**可能伴随 HTTP 200 返回**，此时必须同样走「刷新 token
     * 重试」—— 否则 access_token 过期后所有请求都会静默失败。
     */
    private static final int[] AUTH_ERR_CODES = {11241, 11242, 11243, 11251, 11261, 11265};

    private final QQTokenManager tokenManager;
    private final QQReplyPool replyPool;
    private final HttpClient http;
    private final int timeoutSeconds;
    /** API 域名（生产 / 沙箱）。 */
    private final String apiBase;

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool) {
        this(tokenManager, replyPool, API_BASE_PROD, 15);
    }

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool, int timeoutSeconds) {
        this(tokenManager, replyPool, API_BASE_PROD, timeoutSeconds);
    }

    /**
     * @param apiBase {@link #API_BASE_PROD} 或 {@link #API_BASE_SANDBOX}
     */
    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool, String apiBase) {
        this(tokenManager, replyPool, apiBase, 15);
    }

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool,
                            String apiBase, int timeoutSeconds) {
        this.tokenManager = tokenManager;
        this.replyPool = replyPool;
        this.apiBase = apiBase == null || apiBase.isEmpty() ? API_BASE_PROD : apiBase;
        this.timeoutSeconds = timeoutSeconds;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    // ------------------------------------------------------------------ //
    // 基础请求
    // ------------------------------------------------------------------ //

    /**
     * 网络异常后重试是否安全（不会造成重复副作用）。
     *
     * <p>判据分两段：
     * <ol>
     *   <li><b>失败发生在哪个阶段</b>。连接阶段失败 = 请求根本没送达 →
     *       任何请求都可安全重试。读超时意味着请求**可能已被服务端处理**。</li>
     *   <li><b>请求是否幂等/带去重键</b>。GET 天然幂等；消息发送只有带
     *       {@code msg_id} 或 {@code event_id}（被动回复）时官方才按
     *       {@code msg_id + msg_seq} 去重。</li>
     * </ol>
     *
     * <p>所以：**主动消息遇到读超时不能重试** —— 它没有去重键，重试会让
     * 群里出现两条一模一样的消息。
     */
    private static boolean isRetrySafe(String method, JsonObject payload, boolean connectFailure) {
        if (connectFailure) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method)) {
            return true;
        }
        return payload != null && (payload.has("msg_id") || payload.has("event_id"));
    }

    /**
     * REST 请求。
     *
     * <ul>
     *   <li>401/403：token 失效自动刷新重试一次</li>
     *   <li>网络异常（超时/连接失败）：短暂退避重试一次</li>
     *   <li>429：流量限制，不刷新 token、不重试，直接抛出交由上层降级</li>
     * </ul>
     */
    public JsonObject request(String method, String path, JsonObject payload,
                              boolean retryOnAuth, int netAttempt) {
        // 先取一次 token 并留住「本次实际使用的那枚」：收到 401 时只作废
        // 这一枚，避免误伤其他线程刚刷新的新 token。
        String auth = tokenManager.authHeader();
        String usedToken = auth.startsWith("QQBot ") ? auth.substring("QQBot ".length()) : auth;

        HttpRequest.BodyPublisher body =
                payload == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(payload.toString());
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(apiBase + path))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Content-Type", "application/json")
                .header("Authorization", auth)
                .header("X-Union-Appid", tokenManager.getAppid());
        if ("GET".equalsIgnoreCase(method)) {
            builder.GET();
        } else if ("DELETE".equalsIgnoreCase(method)) {
            builder.DELETE();
        } else {
            builder.method(method, body);
        }
        HttpRequest request = builder.build();

        HttpResponse<String> resp;
        try {
            resp = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QQOfficialAPIError(0, 0, Lang.t("k.942de3445f"), "");
        } catch (java.net.ConnectException e) {
            // 连接阶段失败：请求未送达 → 可安全重试
            if (netAttempt < 1 && isRetrySafe(method, payload, true)) {
                sleep(1000);
                return request(method, path, payload, retryOnAuth, netAttempt + 1);
            }
            throw new QQOfficialAPIError(0, 0, Lang.t("k.82fbbbbc34") + e.getMessage(), "");
        } catch (java.net.http.HttpTimeoutException e) {
            // 读超时：请求**可能已被服务端处理**。只有幂等/带去重键才重试。
            if (netAttempt < 1 && isRetrySafe(method, payload, false)) {
                sleep(1000);
                return request(method, path, payload, retryOnAuth, netAttempt + 1);
            }
            throw new QQOfficialAPIError(0, 0, Lang.t("k.82fbbbbc34") + e.getMessage(), "");
        } catch (Exception e) {
            throw new QQOfficialAPIError(0, 0, Lang.t("k.82fbbbbc34") + e.getMessage(), "");
        }

        String traceId = resp.headers().firstValue("X-Tps-Trace-Id").orElse("");
        String text = resp.body() == null ? "" : resp.body();

        // 解析响应体（业务错误可能藏在 HTTP 200 里）
        JsonObject bodyObj = null;
        if (resp.statusCode() != 204 && !text.isBlank()) {
            try {
                JsonElement parsed = JsonParser.parseString(text);
                if (parsed.isJsonObject()) {
                    bodyObj = parsed.getAsJsonObject();
                }
            } catch (Exception ignored) {
                bodyObj = null;
            }
        }

        // 业务错误码：官方文档明确字段名是 err_code（少数历史接口用
        // code），成功时为 0；HTTP 状态码可能仍是 200。
        Integer errCode = null;
        if (bodyObj != null) {
            JsonElement raw = bodyObj.has("err_code") ? bodyObj.get("err_code")
                    : (bodyObj.has("code") ? bodyObj.get("code") : null);
            if (raw != null && raw.isJsonPrimitive()) {
                try {
                    errCode = raw.getAsInt();
                } catch (Exception ignored) {
                    errCode = null;
                }
            }
        }

        // 鉴权失效：token 过期/校验失败（HTTP 401/403 或 body err_code
        // 11241/11242/11243 —— 官方公共错误码里的 token 类错误）。
        // 403 多为权限/开通问题，刷 token 无用还会形成循环；仅 401 或
        // token 类 err_code 才判定鉴权失效并刷新重试。
        boolean isAuthErr = resp.statusCode() == 401
                || (errCode != null && isAuthErrCode(errCode));
        if (isAuthErr && retryOnAuth) {
            tokenManager.invalidate(usedToken);
            // 透传 netAttempt：网络异常重试后若又遇到鉴权失败，重试次数
            // 不应被重置（否则最坏情况请求次数翻倍）
            return request(method, path, payload, false, netAttempt);
        }

        // 429 流量限制：不刷新 token、不重试，事件级直接抛出，
        // 避免把限流误判为 token 失效导致无效刷新。
        if (resp.statusCode() == 429) {
            throw new QQOfficialAPIError(429, errCode == null ? 42900 : errCode,
                    Lang.t("k.16125de336"), traceId);
        }

        // 业务错误（err_code != 0，HTTP 可能 200）：以 err_code 为准，
        // 不依据 message 判定（官方文档明确 message 可能随时调整）。
        if (errCode != null && errCode != 0) {
            String errMsg = bodyObj != null && bodyObj.has("message") && !bodyObj.get("message").isJsonNull()
                    ? bodyObj.get("message").getAsString()
                    : trim(text, 200);
            String tid = bodyObj != null && bodyObj.has("trace_id") && !bodyObj.get("trace_id").isJsonNull()
                    ? bodyObj.get("trace_id").getAsString() : traceId;
            throw new QQOfficialAPIError(resp.statusCode(), errCode, errMsg, tid);
        }

        if (resp.statusCode() >= 400) {
            int code = errCode == null ? resp.statusCode() * 100 : errCode;
            String message = bodyObj != null && bodyObj.has("message") && !bodyObj.get("message").isJsonNull()
                    ? bodyObj.get("message").getAsString() : trim(text, 200);
            throw new QQOfficialAPIError(resp.statusCode(), code, message, traceId);
        }

        if (bodyObj != null) {
            return bodyObj;
        }
        return new JsonObject();
    }

    public JsonObject request(String method, String path) {
        return request(method, path, null, true, 0);
    }

    public JsonObject request(String method, String path, JsonObject payload) {
        return request(method, path, payload, true, 0);
    }

    private static boolean isAuthErrCode(int code) {
        for (int c : AUTH_ERR_CODES) {
            if (c == code) {
                return true;
            }
        }
        return false;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    // ------------------------------------------------------------------ //
    // 具体接口
    // ------------------------------------------------------------------ //

    /** 取 WebSocket 网关地址（{@code /gateway}）。 */
    public String getWssUrl() {
        JsonObject data = request("GET", "/gateway");
        if (data.has("url") && !data.get("url").isJsonNull()) {
            return data.get("url").getAsString();
        }
        return null;
    }

    /**
     * 发送群消息文本。
     *
     * <p>被动回复降级链：msg_id 池（msg_seq 递增）→ event_id 池 → 主动
     * 消息（可能受月度限额）。
     */
    public JsonObject sendGroupMessage(String groupOpenid, String content,
                                       String msgId, Integer msgSeq) {
        String useMsgId = msgId;
        Integer useSeq = msgSeq;
        if (useMsgId == null) {
            String[] taken = replyPool.take(groupOpenid);
            if (taken != null) {
                useMsgId = taken[0];
                useSeq = Integer.parseInt(taken[1]);
            }
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("msg_type", MSG_TYPE_TEXT);
        payload.addProperty("content", content);
        if (useMsgId != null && !useMsgId.isEmpty()) {
            payload.addProperty("msg_id", useMsgId);
            if (useSeq != null) {
                payload.addProperty("msg_seq", useSeq);
            }
        } 
        // msg_id 用尽 → 发主动消息（payload 不带回复字段）。
        // **不用 event_id**：官方对 event_id 回复限制严格（40034027
        // 「对应事件不能回复消息」），时效还短、失败率高。
        // 只用 msg_id 池，这也是 gensokyo 的做法。
        return request("POST", "/v2/groups/" + groupOpenid + "/messages", payload);
    }

    /** 发送单聊消息文本。 */
    public JsonObject sendUserMessage(String userOpenid, String content,
                                      String msgId, Integer msgSeq) {
        String useMsgId = msgId;
        Integer useSeq = msgSeq;
        if (useMsgId == null) {
            String[] taken = replyPool.take("c2c:" + userOpenid);
            if (taken != null) {
                useMsgId = taken[0];
                useSeq = Integer.parseInt(taken[1]);
            }
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("msg_type", MSG_TYPE_TEXT);
        payload.addProperty("content", content);
        if (useMsgId != null && !useMsgId.isEmpty()) {
            payload.addProperty("msg_id", useMsgId);
            if (useSeq != null) {
                payload.addProperty("msg_seq", useSeq);
            }
        }
        // 同上：msg_id 用尽直接发主动消息，不用 event_id
        return request("POST", "/v2/users/" + userOpenid + "/messages", payload);
    }

    /**
     * 从 /files 上传的返回体里取出 file_info。
     *
     * <p>官方返回体形如 {@code {"file_info": "..."}}；历史上也见过「整个
     * 返回体就是 file_info 包装」的形态。两条发送路径（群聊 / 单聊）必须用
     * **同一套**判定 —— 否则同一份返回在群聊能发、单聊报「上传返回异常」。
     */
    public static String extractFileInfo(JsonObject data) {
        if (data == null) {
            return null;
        }
        if (data.has("file_info") && !data.get("file_info").isJsonNull()) {
            JsonElement e = data.get("file_info");
            String s = e.isJsonPrimitive() ? e.getAsString() : e.toString();
            if (!s.isEmpty() && !"{}".equals(s)) {
                return s;
            }
        }
        if (!data.has("file_info") && data.size() > 0) {
            String s = data.toString();
            if (!s.isEmpty() && !"{}".equals(s)) {
                return s;
            }
        }
        return null;
    }

    /**
     * 上传并发送群富媒体消息。
     *
     * @param fileType 1=图片 2=视频 3=语音；{@code url} 需为公网可访问地址。
     * @param useReplyPool {@code false} 时强制主动消息（不消耗被动回复额度）
     *                     —— 多图连发场景应传 false，把宝贵的 msg_id seq
     *                     留给文本。
     */
    public JsonObject sendGroupMediaMessage(String groupOpenid, int fileType, String url,
                                            String msgId, Integer msgSeq, int srv,
                                            boolean useReplyPool) {
        JsonObject info = uploadMedia("/v2/groups/" + groupOpenid + "/files", fileType, url, srv);
        String fileInfo = extractFileInfo(info);
        if (fileInfo == null) {
            throw new QQOfficialAPIError(500, 500,
                    Lang.t("k.dd8bc800b4") + (info == null ? "null" : info.toString()), "");
        }
        return sendMedia("/v2/groups/" + groupOpenid + "/messages", groupOpenid, fileInfo,
                msgId, msgSeq, useReplyPool, true);
    }

    /** 将本地生成的 PNG 上传到目标群，再使用该群的被动回复额度发图。 */
    public JsonObject sendGroupPng(String groupOpenid, byte[] png) {
        if (png == null || png.length == 0 || png.length > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("图片为空或超过 QQ 直传上限");
        }
        String groupPath = "/v2/groups/" + groupOpenid;
        JsonObject upload = new JsonObject();
        upload.addProperty("file_type", 1);
        upload.addProperty("file_name", "serverlink.png");
        upload.addProperty("file_data", java.util.Base64.getEncoder().encodeToString(png));
        upload.addProperty("srv_send_msg", false);
        JsonObject result = request("POST", groupPath + "/files", upload);
        JsonElement info = result == null ? null : result.get("file_info");
        if (info == null || !info.isJsonPrimitive() || !info.getAsJsonPrimitive().isString()
                || info.getAsString().isBlank()) {
            throw new IllegalStateException("QQ 群图片上传未返回 file_info");
        }
        return sendMedia(groupPath + "/messages", groupOpenid, info.getAsString(), null, null, true, true);
    }

    /** 上传并发送单聊富媒体消息。 */
    public JsonObject sendUserMediaMessage(String userOpenid, int fileType, String url,
                                           String msgId, Integer msgSeq, int srv,
                                           boolean useReplyPool) {
        JsonObject info = uploadMedia("/v2/users/" + userOpenid + "/files", fileType, url, srv);
        String fileInfo = extractFileInfo(info);
        if (fileInfo == null) {
            throw new QQOfficialAPIError(500, 500,
                    Lang.t("k.dd8bc800b4") + (info == null ? "null" : info.toString()), "");
        }
        return sendMedia("/v2/users/" + userOpenid + "/messages", "c2c:" + userOpenid, fileInfo,
                msgId, msgSeq, useReplyPool, false);
    }

    private JsonObject sendMedia(String path, String poolKey, String fileInfo,
                                  String msgId, Integer msgSeq, boolean useReplyPool,
                                  boolean isGroup) {
        String useMsgId = msgId;
        Integer useSeq = msgSeq;
        if (useMsgId == null && useReplyPool) {
            String[] taken = replyPool.take(poolKey);
            if (taken != null) {
                useMsgId = taken[0];
                useSeq = Integer.parseInt(taken[1]);
            }
        }

        JsonObject media = new JsonObject();
        media.addProperty("file_info", fileInfo);
        JsonObject payload = new JsonObject();
        payload.addProperty("msg_type", MSG_TYPE_MEDIA);
        payload.add("media", media);
        payload.addProperty("content", "");
        if (useMsgId != null && !useMsgId.isEmpty()) {
            payload.addProperty("msg_id", useMsgId);
            if (useSeq != null) {
                payload.addProperty("msg_seq", useSeq);
            }
        }
        // 同上：不用 event_id 通道
        return request("POST", path, payload);
    }

    private JsonObject uploadMedia(String path, int fileType, String url, int srv) {
        JsonObject file = new JsonObject();
        file.addProperty("type", fileType);
        file.addProperty("url", url);
        file.addProperty("srv", srv);

        JsonObject media = new JsonObject();
        media.add("file", file);

        JsonObject payload = new JsonObject();
        payload.add("media", media);
        return request("POST", path, payload);
    }

    /** 获取群成员列表（官方接口在部分场景下不可用，失败时抛异常由上层降级）。 */
    public JsonObject getGroupMemberList(String groupOpenid) {
        return request("GET", "/v2/groups/" + groupOpenid + "/members");
    }
}
