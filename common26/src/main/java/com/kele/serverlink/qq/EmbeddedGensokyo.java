package com.kele.serverlink.qq;

import com.kele.serverlink.util.Lang;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.ws.IdMapper;
import com.kele.serverlink.ws.QQOfficialClient;

import java.util.List;

/**
 * 内置官方 QQbot 转接器（重写版 gensokyo 的核心）。
 *
 * <p>作用：在**进程内**把 OneBot v11 语义与 QQ 官方开放平台协议互转，
 * 让用户不用额外跑 gensokyo / NapCat，也能使用 onebot 模式。
 *
 * <h2>方向一：OneBot 动作 → 官方 API</h2>
 * 上层通过 {@link OneBotGateway} 产出 OneBot 语义调用（{@code List<Segment>}），
 * 这里把段转成官方消息体（文本拼接 + @ 提及），再用
 * {@link QQOfficialClient} 调官方 REST。返回 OneBot 风格响应，上层无感。
 *
 * <h2>方向二：官方事件 → OneBot v11 事件</h2>
 * {@link #toOneBotEvent} 把官方 dispatch（群 @ 消息 / C2C 消息）转成 OneBot v11
 * 事件 JSON（{@code post_type=message}、{@code message=[{type,data}]}、
 * 虚拟号 group_id/user_id），随后由主类交给 {@code onOneBotEvent} —— 与
 * 「外部 onebot 服务端推事件」走的是同一条路径。
 *
 * <h2>能力边界（官方协议限制，非实现取舍）</h2>
 * <ul>
 *   <li>群成员列表：官方不开放 → 返回空数组（{@code supportsMemberList=false}）</li>
 *   <li>群名片：官方不开放 → 返回 failed</li>
 *   <li>图片：官方需要先上传富媒体再发 {@code msg_type=7}；这里对 onebot
 *       image 段做降级（保留 URL 文本），完整富媒体见待办</li>
 *   <li>群号/用户号：官方只给 openid → 统一经 {@link IdMapper} 转成虚拟号</li>
 * </ul>
 */
public final class EmbeddedGensokyo implements OneBotTransport {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/EmbeddedGensokyo");

    private final QQOfficialClient api;
    private final IdMapper idMapper;
    private final YamlConfig config;
    private final String appId;
    /**
     * 每个会话（群 openid / 用户 openid）最近一条消息 id，用于**被动回复**
     * （带 msg_id 不占主动消息额度）。
     *
     * <p>必须按会话分开记：官方 msg_id 有生命周期且绑定会话，拿 A 群的
     * msg_id 去回 B 群会被拒（自查发现的缺陷，原来是全局单值）。
     */
    private final java.util.Map<String, String> lastMsgIdBySession =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * msg_seq 管理：会话 → 当前 seq 属于哪个 msg_id、已用到第几。
     *
     * <p>官方规则：同一 msg_id 最多被动回复 5 次，seq 要在 1–5 递增不重复。
     * 全局循环计数会让第 6 条绕回 1 → 官方拒绝 → 丢消息。
     */
    private final Object seqLock = new Object();
    private final java.util.Map<String, String> seqOwnerMsgId =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Integer> seqBySession =
            new java.util.concurrent.ConcurrentHashMap<>();

    public EmbeddedGensokyo(QQOfficialClient api, IdMapper idMapper, YamlConfig config, String appId) {
        this.api = api;
        this.idMapper = idMapper;
        this.config = config;
        this.appId = appId == null ? "" : appId;
    }

    @Override
    public boolean isConnected() {
        // 官方栈的连接状态由 ws 客户端维护；这里只要客户端对象在就认为可尝试发送
        return api != null;
    }

    // ------------------------------------------------------------------ //
    // OneBot 动作 → 官方 API
    // ------------------------------------------------------------------ //

    @Override
    public JsonObject sendGroupMessage(String groupId, List<Segment> segments) {
        String openid = resolveOpenid(groupId);
        if (openid == null) {
            return failed(Lang.t("k.4a40a2717c") + groupId + Lang.t("k.4f1f3ec38d"));
        }
        String content = toOfficialContent(segments, true);
        // **交给 QQReplyPool 池化**（gensokyo 的做法）：
        // 每条收到的消息都被 add 进池，发送时 take 出一个「还没用满 5 次」的
        // msg_id，各自 seq 从 1 开始 —— 连发再多条也不会撞官方的单 msg_id
        // 上限。旧实现固定用「最近一条 msg_id」，连发 5 条后只能转主动消息
        // （有配额），这才是「短时间多条丢消息」的真正来源。
        JsonObject resp = api.sendGroupMessage(openid, content, null, null);
        logResult(Lang.t("k.0c9890b80b"), groupId, resp);
        return ok(resp);
    }

    /**
     * 上传文件到群（官方富媒体通道）。
     *
     * <p>EmbeddedGensokyo 实现的是 {@link OneBotTransport}（由 OneBotGateway
     * 包装），不是 QQGateway —— 所以这里返回 OneBot 风格的 JSON，而不是抛
     * 网关异常。
     */
    @Override
    public JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        String openid = resolveOpenid(groupId);
        if (openid == null || openid.isEmpty()) {
            return failed(Lang.t("k.4a40a2717c") + groupId + Lang.t("k.78d3777a80"));
        }
        // 官方只接受 URL（腾讯服务器去拉），而 GitHub 下载地址是 302，
        // 且国内访问不稳定 —— 依次尝试「直链 → 原地址 → 加速镜像」。
        String mirrors = config.getString("system.update.download_mirror", "");
        if (mirrors.isBlank()) mirrors = config.getString("update.download_mirror",
                "https://ghproxy.net/,https://gh-proxy.com/");
        java.util.List<String> candidates =
                com.kele.serverlink.util.DirectUrl.candidates(fileUrl, mirrors);
        Exception last = null;
        for (int i = 0; i < candidates.size(); i++) {
            String u = candidates.get(i);
            try {
                JsonObject resp = api.sendGroupMediaMessage(openid, 4, u,
                        null, null, 1, true);
                logResult(Lang.t("k.56acdad467"), groupId, resp);
                if (i > 0) {
                    LOGGER.info("[内置转接器] 第 {} 个地址才成功（共 {} 个）",
                            i + 1, candidates.size());
                }
                // 必须包成 OneBot 风格：外层 OneBotGateway.checkResponse 按
                // status/retcode 判成功，官方原始响应没有这俩字段会被误判失败。
                return ok(resp);
            } catch (Exception e) {
                last = e;
                LOGGER.warn("[内置转接器] 第 {}/{} 个地址上传失败: {}",
                        i + 1, candidates.size(), e.toString());
            }
        }
        String why = Lang.t("k.c7c1d84d94")
                + (last == null ? Lang.t("k.7ac4200fd2") : last.getMessage());
        LOGGER.warn("[内置转接器] {}（fileType=4, url={}）", why, fileUrl);
        return failed(why);
    }

    public JsonObject sendPrivateMessage(String userId, List<Segment> segments) {
        String openid = resolveOpenid(userId);
        if (openid == null) {
            return failed(Lang.t("k.fdd9c08d97") + userId + Lang.t("k.78d3777a80"));
        }
        String content = toOfficialContent(segments, false);
        // 同上：交给 QQReplyPool 池化（key 为 "c2c:" + openid，与投递处一致）
        JsonObject resp = api.sendUserMessage(openid, content, null, null);
        logResult(Lang.t("k.092a84114b"), userId, resp);
        return ok(resp);
    }

    @Override
    public JsonObject sendTempMessage(String groupId, String userId, List<Segment> segments) {
        // 官方没有「群临时会话」，按私聊处理（与 gensokyo 的降级一致）
        return sendPrivateMessage(userId, segments);
    }

    @Override
    public JsonObject getGroupMemberList(String groupId) {
        // 官方开放平台不提供群成员列表接口 —— 明确返回空数组而不是报错，
        // 让上层（如 #群成员）能优雅降级
        JsonObject out = failed(Lang.t("k.e883a27f40"));
        out.add("data", new JsonArray());
        return out;
    }

    @Override
    public JsonObject getLoginInfo() {
        JsonObject out = new JsonObject();
        out.addProperty("status", "ok");
        out.addProperty("retcode", 0);
        JsonObject data = new JsonObject();
        // 官方只有 openid / appid，没有真实 QQ 号 —— 用 appid 作为稳定标识
        data.addProperty("user_id", appId);
        data.addProperty("nickname", "kele-serverlink");
        out.add("data", data);
        return out;
    }

    @Override
    public JsonObject setGroupCard(String groupId, String userId, String card) {
        return failed(Lang.t("k.689e96bc48"));
    }

    @Override
    public JsonObject sendGroupNotice(String groupId, String content) {
        return failed(Lang.t("k.70beb5b207"));
    }

    // ------------------------------------------------------------------ //
    // 段 → 官方消息内容
    // ------------------------------------------------------------------ //

    /**
     * 把 OneBot 消息段拼成官方消息文本。
     *
     * <p>官方文本消息支持 {@code <@openid>} 形式的提及；这里把 at 段转成
     * 「@显示名」（更稳，避免 openid 映射失败时整条消息发不出去）。
     */
    private String toOfficialContent(List<Segment> segments, boolean isGroup) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            switch (s.type) {
                case "text":
                    sb.append(s.getText());
                    break;
                case "at": {
                    String target = s.getTarget();
                    if ("all".equals(target)) {
                        sb.append(Lang.t("k.7dbd0e4678"));
                    } else {
                        String name = target;
                        if (idMapper != null) {
                            String virtual = idMapper.toVirtualUser(target);
                            if (!virtual.equals(target)) {
                                name = virtual;
                            }
                        }
                        sb.append("@").append(name).append(' ');
                    }
                    break;
                }
                case "image": {
                    // 富媒体（msg_type=7）需要先上传再发，本版降级为可读文本；
                    // 保留 URL 便于人工点开，比直接丢更可用
                    String url = imageUrl(s);
                    sb.append(url.isEmpty() ? Lang.t("k.d3e539d4a2") : Lang.t("k.8906cbd29f") + url + "]");
                    break;
                }
                case "face": {
                    String desc = com.kele.serverlink.util.QQEmoji.describe(s.getFaceId());
                    sb.append(desc == null ? Lang.t("k.b102696fa1") : desc);
                    break;
                }
                default:
                    break;
            }
        }
        return sb.toString();
    }

    private static String imageUrl(Segment s) {
        JsonElement e = s.data.get("url");
        if (e != null && !e.isJsonNull()) {
            return e.getAsString();
        }
        e = s.data.get("file");
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    /** 配置形态 id（槽位/虚拟号/真实号）→ 官方 openid。 */
    private String resolveOpenid(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        if (idMapper == null) {
            // 没映射器时：openid 本身就是官方 id 形态（含字母/长串）就直接用
            return id;
        }
        // **先按槽位号查**：配置里填的是真实群号（如 1135458138），它对应的
        // 是「槽位」而不是虚拟号；只调 toOpenid 会返回原值（真实群号），
        // 官方把它当 openid 用就报 40011028「资源不存在」（真机验证抓到）。
        String bySlot = idMapper.openidOfSlot(id);
        if (bySlot != null && !bySlot.isEmpty()) {
            return bySlot;
        }
        String openid = idMapper.toOpenid(id);
        return openid == null || openid.isEmpty() ? null : openid;
    }

    // ------------------------------------------------------------------ //
    // 官方事件 → OneBot v11 事件
    // ------------------------------------------------------------------ //

    /**
     * 把一条官方 dispatch 转成 OneBot v11 事件。
     *
     * @param eventType 官方事件类型（GROUP_AT_MESSAGE_CREATE / C2C_MESSAGE_CREATE …）
     * @param payload   官方 data
     * @param eventId   官方事件 id（用于被动回复）
     * @return OneBot 事件 JSON；非消息事件返回 {@code null}
     */
    public JsonObject toOneBotEvent(String eventType, JsonObject payload, String eventId) {
        boolean isGroup = "GROUP_AT_MESSAGE_CREATE".equals(eventType)
                || "GROUP_MESSAGE_CREATE".equals(eventType);
        boolean isC2c = "C2C_MESSAGE_CREATE".equals(eventType);
        if (!isGroup && !isC2c) {
            return null;
        }
        String content = extractContent(payload);
        if (content == null) {
            content = "";
        }
        // 纯附件消息（私聊只发一张图片）content 为空、图片在 attachments。
        // 不能在这里就判空丢弃 —— 否则 embedded 模式纯图片消息全丢。
        boolean hasAttachment = attachmentsToSegments(payload) != null;
        // 官方表情包的 XML 标签（<faceType=6,faceId=...,ext=...>）不能原样
        // 进游戏 —— 会变成一大串乱码（用户实测）。替换成 [表情包]。
        content = com.kele.serverlink.util.ColorCodes.stripOfficialTags(content);
        if (content == null) {
            content = "";
        }
        if (content.isEmpty() && !hasAttachment) {
            return null;
        }
        // 官方把「@机器人」渲染成 @<openid>（32 位十六进制）放在消息开头 ——
        // 不剥掉的话整条消息变成 "@C66... #状态"，不以命令前缀开头，
        // 所有命令都会失效（真机验证抓到）。
        content = stripLeadingAt(content);
        String groupOpenid = str(payload, "group_openid", "");
        String userOpenid = str(payload, "author.id", "");
        if (userOpenid.isEmpty() && payload.has("author")) {
            JsonElement a = payload.get("author");
            if (a.isJsonObject()) {
                userOpenid = str(a.getAsJsonObject(), "id", "");
            }
        }
        String msgId = str(payload, "id", "");
        if (!msgId.isEmpty()) {
            // 群消息按 group_openid 记，私聊按 user openid 记
            String sessionKey = isGroup ? groupOpenid : ("c2c:" + userOpenid);
            lastMsgIdBySession.put(sessionKey, msgId);
        }
        String nick = "";
        if (payload.has("author") && payload.get("author").isJsonObject()) {
            JsonObject author = payload.getAsJsonObject("author");
            String username = str(author, "username", "");
            nick = !username.isEmpty() ? username : str(author, "member_openid", "");
        }

        // 官方 → 配置形态：群走槽位/虚拟号，用户走虚拟号
        String groupId = groupOpenid;
        if (isGroup && idMapper != null) {
            String slot = idMapper.slotOfOpenid(groupOpenid);
            if (slot != null) {
                groupId = slot;
            } else {
                // 管理槽禁止自动绑（任意群抢占 = 全群管理员）；只能管理员手动 #绑群
                List<String> slots = config.getIdList("connector.QQ.permissions.group_ids");
                String bound = idMapper.autoBindSlot(groupOpenid, slots,
                        config.getIdList("connector.QQ.permissions.admin_group_ids"));
                groupId = bound != null ? bound : idMapper.toVirtualGroup(groupOpenid);
            }
        }
        String userId = idMapper != null ? idMapper.toVirtualUser(userOpenid) : userOpenid;

        // 组装 OneBot v11 事件（与外部服务端推上来的结构一致）
        JsonObject raw = new JsonObject();
        raw.addProperty("post_type", "message");
        raw.addProperty("message_type", isGroup ? "group" : "private");
        raw.addProperty("time", System.currentTimeMillis() / 1000L);
        raw.addProperty("self_id", appId);
        raw.addProperty("group_id", groupId);
        raw.addProperty("user_id", userId);
        // 官方把图片/语音/文件放在 attachments（content 可能只有一个 @），
        // 不解析的话纯图片消息转出来的 message 段为空 → 下游丢弃
        JsonArray segs = contentToSegments(content);
        JsonArray attSegs = attachmentsToSegments(payload);
        if (attSegs != null) {
            for (JsonElement e : attSegs) {
                segs.add(e);
            }
        }
        raw.add("message", segs);
        raw.addProperty("raw_message", content);
        JsonObject sender = new JsonObject();
        sender.addProperty("user_id", userId);
        sender.addProperty("nickname", nick.isEmpty() ? Lang.t("k.cccbf4ad6d") : nick);
        sender.addProperty("card", nick);
        raw.add("sender", sender);
        return raw;
    }

    /**
     * 剥离消息开头的 {@code @<openid>}（@机器人）。
     *
     * <p>官方 content 里 @ 会渲染成 {@code @C6627B1B00DC74E23F0A1D2B11D033B9}
     * 这种 32 位十六进制形态。只剥**开头**的那个 —— 中间 @ 其他成员的应该
     * 保留（转成 at 段，游戏内能看到「@某人」）。
     */
    /**
     * 剥离消息开头的 {@code @<openid>}（@机器人）。
     *
     * <p>官方 content 里 @ 会渲染成 {@code @C6627B1B00DC74E23F0A1D2B11D033B9}
     * 这种 32 位十六进制形态，**并且后面跟的空白可能是零宽字符**
     * （\u200B / \uFEFF / \u2060）—— 用 {@code \\s} 正则匹配不到，
     * 消息就变成「@xxx #状态」，命令全部失效（真机验证抓到）。
     * 这里改成手写解析：跳过十六进制串，再跳过所有空白/零宽字符。
     */
    private static String stripLeadingAt(String content) {
        if (content == null) {
            return null;
        }
        // 先跳过**前导**空白/零宽字符：官方消息可能以 \u200B 之类开头，
        // 直接 startsWith("@") 会失败（真机验证抓到的漏判）。
        int start = 0;
        while (start < content.length() && isBlankOrZeroWidth(content.charAt(start))) {
            start++;
        }
        String s = content.substring(start);
        if (!s.startsWith("@")) {
            return content;
        }
        int i = 1;
        while (i < s.length() && Character.digit(s.charAt(i), 16) >= 0) {
            i++;
        }
        if (i - 1 < 20) {
            // @ 后面不足 20 位十六进制 → 不是 openid，原样返回
            return content;
        }
        while (i < s.length() && isBlankOrZeroWidth(s.charAt(i))) {
            i++;
        }
        return s.substring(i);
    }

    /** 空白或零宽字符。 */
    private static boolean isBlankOrZeroWidth(char c) {
        return Character.isWhitespace(c)
                || Character.isSpaceChar(c)
                || c == '\u00A0' || c == '\u200B' || c == '\u200C'
                || c == '\u200D' || c == '\u2060' || c == '\uFEFF';
    }

/** 开头 {@code @<28-36 位十六进制>} 后跟空白。 */
    private static final java.util.regex.Pattern LEADING_AT =
            java.util.regex.Pattern.compile(
                    "^@[0-9A-Fa-f]{28,36}[\\s\\u00A0\\u1680\\u2000-\\u200A"
                    + "\\u2028\\u2029\\u202F\\u205F\\u3000]+");

    /**
     * 官方纯文本 → OneBot 消息段数组。
     *
     * <p>官方把图片等富媒体放在 {@code attachments}，且 content 里是占位文本；
     * 这里识别 {@code <@openid>} 形式的提及转成 at 段，其余按 text 处理。
     */
    /**
     * 官方 {@code attachments} → OneBot v11 message 段。
     *
     * <p>图片转 {@code image} 段（file/url 都填，下游 toPlainText 会渲染成
     * {@code [图片]} 或 CICode）；语音/视频/文件降级为文本段，避免消息被吞。
     *
     * @return 转换结果；没有 attachments 时返回 {@code null}
     */
    private JsonArray attachmentsToSegments(JsonObject payload) {
        if (payload == null || !payload.has("attachments")
                || !payload.get("attachments").isJsonArray()) {
            return null;
        }
        JsonArray out = new JsonArray();
        for (JsonElement el : payload.getAsJsonArray("attachments")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject a = el.getAsJsonObject();
            String type = str(a, "content_type", "");
            String url = str(a, "url", "");
            String filename = str(a, "filename", "");
            if (type.startsWith("image")) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "image");
                JsonObject data = new JsonObject();
                data.addProperty("file", url.isEmpty() ? filename : url);
                if (!url.isEmpty()) {
                    data.addProperty("url", url);
                }
                if (!filename.isEmpty()) {
                    data.addProperty("name", filename);
                }
                seg.add("data", data);
                out.add(seg);
            } else if (type.startsWith("voice") || type.startsWith("audio")
                    || type.startsWith("video")) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "text");
                JsonObject data = new JsonObject();
                data.addProperty("text", type.startsWith("video") ? Lang.t("k.45df03d120") : Lang.t("k.80ef9be99c"));
                seg.add("data", data);
                out.add(seg);
            } else if (!type.isEmpty()) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "text");
                JsonObject data = new JsonObject();
                data.addProperty("text", filename.isEmpty() ? Lang.t("k.6730000b09") : Lang.t("k.6682e3eef0") + filename + "]");
                seg.add("data", data);
                out.add(seg);
            }
        }
        return out.size() == 0 ? null : out;
    }

    private JsonArray contentToSegments(String content) {
        JsonArray arr = new JsonArray();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<@!?([0-9A-Za-z_\\-]+)>").matcher(content);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                arr.add(textSegment(content.substring(last, m.start())));
            }
            JsonObject at = new JsonObject();
            at.addProperty("type", "at");
            JsonObject d = new JsonObject();
            d.addProperty("qq", m.group(1));
            at.add("data", d);
            arr.add(at);
            last = m.end();
        }
        if (last < content.length()) {
            arr.add(textSegment(content.substring(last)));
        }
        if (arr.isEmpty()) {
            arr.add(textSegment(content));
        }
        return arr;
    }

    private static JsonObject textSegment(String text) {
        JsonObject seg = new JsonObject();
        seg.addProperty("type", "text");
        JsonObject d = new JsonObject();
        d.addProperty("text", text);
        seg.add("data", d);
        return seg;
    }

    private static String extractContent(JsonObject payload) {
        if (payload.has("content")) {
            JsonElement e = payload.get("content");
            return e.isJsonNull() ? "" : e.getAsString();
        }
        if (payload.has("message")) {
            JsonElement msg = payload.get("message");
            if (msg.isJsonPrimitive()) {
                return msg.getAsString();
            }
            if (msg.isJsonObject()) {
                return str(msg.getAsJsonObject(), "content", "");
            }
        }
        return "";
    }

    private static String str(JsonObject obj, String dotted, String def) {
        JsonElement cur = obj;
        for (String part : dotted.split("\\.")) {
            if (cur == null || !cur.isJsonObject()) {
                return def;
            }
            cur = cur.getAsJsonObject().get(part);
        }
        return cur == null || cur.isJsonNull() ? def : cur.getAsString();
    }

    // ------------------------------------------------------------------ //
    // 响应封装
    // ------------------------------------------------------------------ //

    private static JsonObject ok(JsonObject officialResp) {
        JsonObject out = new JsonObject();
        out.addProperty("status", "ok");
        out.addProperty("retcode", 0);
        out.add("data", officialResp == null ? new JsonObject() : officialResp);
        return out;
    }

    private static JsonObject failed(String why) {
        JsonObject out = new JsonObject();
        out.addProperty("status", "failed");
        out.addProperty("retcode", 100);
        // OneBot v11 习惯用 message，kz 习惯用 wording —— 两个都写，
        // 上层无论读哪个都能拿到原因
        out.addProperty("wording", why);
        out.addProperty("message", why);
        return out;
    }

    private void logResult(String kind, String target, JsonObject resp) {
        if (resp == null) {
            LOGGER.warn("[内置转接器] {} -> {} 无响应", kind, target);
            return;
        }
        JsonObject err = resp.has("code") || resp.has("message") ? resp : null;
        if (err != null && (resp.has("code") || resp.has("message"))) {
            LOGGER.warn("[内置转接器] {} -> {} 官方返回: {}", kind, target, resp);
        }
    }

    /** 取该会话最近一条消息 id（被动回复），用后不清空（官方允许多次回复同一 msg_id）。 */
    private String takeMessageId(String sessionKey) {
        return lastMsgIdBySession.get(sessionKey);
    }

    /**
     * 计算本次被动回复的 {@code msg_seq}。
     *
     * <p>官方规则：同一个 {@code msg_id} 最多回复 <b>5 次</b>，且 {@code msg_seq}
     * 要在 1–5 内递增、不能重复。旧实现是**全局**计数器 {@code seq % 5 + 1}：
     * <ul>
     *   <li>同一个 msg_id 连发第 6 条时 seq 绕回 1 → 官方直接拒绝，消息丢失
     *       （真机反馈「短时间内的多条也会丢」）；</li>
     *   <li>不同群共用一个计数器 → 每个群拿到的 seq 也不连续。</li>
     * </ul>
     *
     * <p>正确做法：按会话记录「当前 seq 属于哪个 msg_id」。msg_id 变了就从 1
     * 重新开始；同一个 msg_id 用满 5 次后返回 {@code null}，调用方改发主动
     * 消息（不带 msg_id），而不是拿一个非法的 seq 去撞官方限制。
     *
     * @return 1–5 的 seq；{@code null} 表示该 msg_id 已用尽，应改发主动消息
     */
    private Integer nextSeqFor(String sessionKey, String msgId) {
        if (msgId == null || msgId.isEmpty()) {
            return null;   // 没有 msg_id 本来就是主动消息，不需要 seq
        }
        synchronized (seqLock) {
            String owner = seqOwnerMsgId.get(sessionKey);
            if (!msgId.equals(owner)) {
                // 换了一条新消息 → seq 重新从 1 开始
                seqOwnerMsgId.put(sessionKey, msgId);
                seqBySession.put(sessionKey, 1);
                return 1;
            }
            int used = seqBySession.getOrDefault(sessionKey, 0) + 1;
            if (used > 5) {
                LOGGER.warn(Lang.t("k.291454814d"));
                return null;
            }
            seqBySession.put(sessionKey, used);
            return used;
        }
    }
}
