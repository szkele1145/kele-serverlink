package com.kele.serverlink.gateway;

import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.util.KeleFileLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多通道网关管理器（v1.0.4）。
 *
 * <p><b>设计要点</b>
 * <p>--------------------
 * 1. <b>多平台并存</b>：QQ / Telegram / Discord 可同时开启，互不影响。
 *    每个平台一个 {@link ChatGateway} 实现，配置路径 {@code connector.<平台>.*}。
 * 2. <b>会话标识带平台前缀</b>：内部统一用 {@code 平台:会话id}（如
 *    {@code QQ:123456}、{@code Telegram:-1001234567890}）标识一个会话。
 *    这样绑定系统、语言分组、白名单等以「群号」为键的机制天然隔离，
 *    不同平台的数字 id 不会撞车（TG 的 chat_id 是负数、DC 是雪花 id，
 *    与 QQ 号位数完全不同，但仍可能与用户自定义 id 撞 —— 前缀彻底隔离）。
 * 3. <b>对外发送面向所有通道</b>：游戏内聊天 → 广播到所有已配置平台的
 *    转发群；群消息 → 只回该平台。
 */
public final class ChatGatewayManager {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Gateway");

    /** 平台实现表：平台标识 → 网关。 */
    private final Map<String, ChatGateway> gateways = new ConcurrentHashMap<>();

    /** 平台 → 该平台的转发会话 id 列表（配置形态，未加前缀）。 */
    private final Map<String, List<String>> forwardTargets = new ConcurrentHashMap<>();

    /** 平台 → 该平台的播报目标会话 id 列表。 */
    private final Map<String, List<String>> noticeTargets = new ConcurrentHashMap<>();

    /** 平台 → 监听的会话 id 列表（留空且无管理会话 = 全部拒绝）。 */
    private final Map<String, List<String>> listenTargets = new ConcurrentHashMap<>();

    /** 平台 → 管理员用户 id 列表。 */
    private final Map<String, List<String>> adminIds = new ConcurrentHashMap<>();

    /** 平台 → 管理会话 id 列表（仅作监听/识别用途，**不再**让全群变管理员）。 */
    private final Map<String, List<String>> adminGroups = new ConcurrentHashMap<>();

    /** 平台 → 「改配置后需私聊」的会话 id 列表（用于未绑群时的私聊配置入口）。 */
    private final Map<String, List<String>> configChatIds = new ConcurrentHashMap<>();

    /** 平台 → 群显示名覆盖（会话 id → 名字）。 */
    private final Map<String, Map<String, String>> groupNames = new ConcurrentHashMap<>();

    /** 平台 → 私聊者是否算管理员。 */
    private final Map<String, Boolean> friendIsAdmin = new ConcurrentHashMap<>();

    /** 会话标识前缀分隔符。 */
    public static final String SEP = ":";

    /** 注册（替换）某平台的网关实现。 */
    public void register(ChatGateway gateway) {
        if (gateway == null) {
            return;
        }
        gateways.put(gateway.platform(), gateway);
        LOGGER.info("[网关] 已注册平台 {}（{}）", gateway.platform(), gateway.type());
    }

    /** 注销某平台。 */
    public void unregister(String platform) {
        if (platform != null) {
            gateways.remove(platform);
        }
    }

    /** 取某平台的网关（未注册返回 null）。 */
    public ChatGateway get(String platform) {
        return platform == null ? null : gateways.get(platform);
    }

    /** 所有已注册平台。 */
    public List<String> platforms() {
        return new ArrayList<>(gateways.keySet());
    }

    /** 已连接的平台。 */
    public List<String> connectedPlatforms() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, ChatGateway> e : gateways.entrySet()) {
            if (e.getValue().isConnected()) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** 组合会话标识：{@code 平台:会话id}。 */
    public static String sessionId(String platform, String rawId) {
        return platform + SEP + (rawId == null ? "" : rawId);
    }

    /** 拆会话标识 → 平台。 */
    public static String platformOf(String sessionId) {
        if (sessionId == null) {
            return "";
        }
        int i = sessionId.indexOf(SEP);
        return i < 0 ? "" : sessionId.substring(0, i);
    }

    /** 拆会话标识 → 原始会话 id。 */
    public static String rawIdOf(String sessionId) {
        if (sessionId == null) {
            return "";
        }
        int i = sessionId.indexOf(SEP);
        return i < 0 ? sessionId : sessionId.substring(i + 1);
    }

    // ---- 配置数据（热重载时整体刷新） ----

    /** 刷新某平台的转发目标。 */
    public void setForwardTargets(String platform, List<String> ids) {
        forwardTargets.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的播报目标。 */
    public void setNoticeTargets(String platform, List<String> ids) {
        noticeTargets.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的监听列表。 */
    public void setListenTargets(String platform, List<String> ids) {
        listenTargets.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的管理员用户。 */
    public void setAdminIds(String platform, List<String> ids) {
        adminIds.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的管理员会话。 */
    public void setAdminGroups(String platform, List<String> ids) {
        adminGroups.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的「允许改配置」会话列表。 */
    public void setConfigChatIds(String platform, List<String> ids) {
        configChatIds.put(platform, ids == null ? List.of() : List.copyOf(ids));
    }

    /** 刷新某平台的群显示名。 */
    public void setGroupNames(String platform, Map<String, String> names) {
        groupNames.put(platform, names == null ? Map.of() : Map.copyOf(names));
    }

    /** 刷新某平台「私聊者是否管理员」。 */
    public void setFriendIsAdmin(String platform, Boolean value) {
        if (value != null) {
            friendIsAdmin.put(platform, value);
        }
    }

    /**
     * 是否管理员：**只认 admin_ids 个人名单**。
     *
     * <p>admin_group_ids 全员管理员、friend_is_admin 任意私聊者全权
     * 都是权限放大链（新成员/其他机器人/任意私聊者可 #执行、改配置、
     * 装插件），已收紧：管理群仅保留监听语义（见 {@link #shouldAccept}），
     * friend_is_admin 不再授予任何管理权限。要管理请把个人 id 填进
     * admin_ids。
     */
    public boolean isAdmin(String platform, String rawGroupId, String rawUserId, boolean isGroup) {
        return rawUserId != null
                && adminIds.getOrDefault(platform, List.of()).contains(rawUserId);
    }

    /**
     * 旧语义的「受信任会话」判定（管理群成员 / friend_is_admin 私聊者）。
     * 仅供低风险兼容判断，**不得**用于管理命令授权。
     */
    public boolean isTrustedSession(String platform, String rawGroupId, String rawUserId,
                                    boolean isGroup) {
        if (isAdmin(platform, rawGroupId, rawUserId, isGroup)) {
            return true;
        }
        if (isGroup && adminGroups.getOrDefault(platform, List.of()).contains(rawGroupId)) {
            return true;
        }
        return !isGroup && Boolean.TRUE.equals(friendIsAdmin.get(platform));
    }

    /** 该会话是否在监听列表里（监听与管理会话都为空 = 默认拒绝所有群）。 */
    public boolean shouldAccept(String platform, String rawGroupId) {
        if (rawGroupId == null || rawGroupId.isEmpty()) {
            return false;
        }
        return listenTargets.getOrDefault(platform, List.of()).contains(rawGroupId)
                || adminGroups.getOrDefault(platform, List.of()).contains(rawGroupId);
    }

    /** 该会话是否允许执行「改配置」这类敏感操作。 */
    public boolean canEditConfig(String platform, String rawGroupId, boolean isGroup) {
        List<String> list = configChatIds.getOrDefault(platform, List.of());
        if (list.isEmpty()) {
            // 没配 = 不允许（安全默认）
            return false;
        }
        return list.contains(rawGroupId);
    }

    /** 取会话显示名。 */
    public String groupNameFor(String platform, String rawGroupId, String fallback) {
        Map<String, String> names = groupNames.get(platform);
        if (names != null) {
            String n = names.get(rawGroupId);
            if (n != null && !n.isEmpty()) {
                return n;
            }
        }
        return fallback;
    }

    /**
     * 所有平台的转发目标（组合会话标识）。
     *
     * <p>回退链（每个平台各自独立）：转发目标 → 监听列表。
     */
    public List<String> allForwardSessions() {
        List<String> out = new ArrayList<>();
        for (String platform : gateways.keySet()) {
            List<String> ids = forwardTargets.get(platform);
            if (ids == null || ids.isEmpty()) {
                ids = listenTargets.get(platform);
            }
            if (ids == null) {
                continue;
            }
            for (String id : ids) {
                out.add(sessionId(platform, id));
            }
        }
        return out;
    }

    /** 所有平台的播报目标（组合会话标识）。 */
    public List<String> allNoticeSessions() {
        List<String> out = new ArrayList<>();
        for (String platform : gateways.keySet()) {
            List<String> ids = noticeTargets.get(platform);
            if (ids == null || ids.isEmpty()) {
                ids = forwardTargets.get(platform);
            }
            if (ids == null || ids.isEmpty()) {
                ids = listenTargets.get(platform);
            }
            if (ids == null) {
                continue;
            }
            for (String id : ids) {
                out.add(sessionId(platform, id));
            }
        }
        return out;
    }

    /** 发送群消息到指定组合会话。 */
    public boolean sendGroup(String sessionId, String text) {
        String platform = platformOf(sessionId);
        String rawId = rawIdOf(sessionId);
        ChatGateway gw = get(platform);
        if (gw == null) {
            return false;
        }
        try {
            List<Segment> segs = new ArrayList<>();
            segs.add(Segment.text(text));
            gw.sendGroupMessage(rawId, segs);
            return true;
        } catch (Exception e) {
            LOGGER.warn("[网关] 发送到 {} 失败: {}", sessionId, e.toString());
            return false;
        }
    }

    /** 发送私聊消息到指定平台的用户。 */
    public boolean sendPrivate(String platform, String rawUserId, String text) {
        ChatGateway gw = get(platform);
        if (gw == null) {
            return false;
        }
        try {
            List<Segment> segs = new ArrayList<>();
            segs.add(Segment.text(text));
            gw.sendPrivateMessage(rawUserId, segs);
            return true;
        } catch (Exception e) {
            LOGGER.warn("[网关] 私聊 {}:{} 失败: {}", platform, rawUserId, e.toString());
            return false;
        }
    }

    /** 某平台是否有任意会话可作为「最近活跃会话」。 */
    public String lastActiveOf(String platform, String fallback) {
        return fallback == null ? "" : fallback;
    }

    /** 只读的会话列表快照。 */
    public Map<String, ChatGateway> snapshot() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(gateways));
    }
}
