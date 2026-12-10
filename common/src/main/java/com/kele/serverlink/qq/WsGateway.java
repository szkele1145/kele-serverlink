package com.kele.serverlink.qq;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.onebot.Segment;
import com.kele.serverlink.ws.QQOfficialAPIError;
import com.kele.serverlink.ws.QQOfficialClient;
import com.kele.serverlink.ws.QQOfficialWSClient;

import java.util.ArrayList;
import java.util.List;

/**
 * QQ 官方开放平台 WS 网关实现。
 *
 * <p>把官方 WS + REST 适配到 {@link QQGateway} 门面，与
 * {@link OneBotGateway} <b>对外行为保持一致</b>。
 *
 * <p>能力差异（官方平台的硬限制，不是本实现的取舍）：
 * <ul>
 *   <li><b>没有群成员列表接口</b> → {@link #supportsMemberList()} 返回
 *       false；调用方应据此降级（如改用「绑定关系」代替成员列表）。</li>
 *   <li><b>没有真实 QQ 号</b>，只有 openid → 绑定关系里存的是 openid。</li>
 *   <li><b>不能改群名片</b>（官方无该接口）→ 返回 false。</li>
 * </ul>
 *
 * <p>这些差异都通过「明确返回不支持」来表达，而不是抛异常或静默失败 ——
 * 上层据此给出**同样的提示文案**，用户在两种模式下的体验一致。
 */
public final class WsGateway implements QQGateway {

    private final QQOfficialWSClient wsClient;
    private final QQOfficialClient api;

    /**
     * ID 反查：配置形态群号（槽位/虚拟号）→ openid。
     *
     * <p>上层传进来的 groupId 可能是三种形态：openid 原文 / 配置槽位号 /
     * 虚拟号。官方 API 只认 openid，所以发送前必须翻回。
     */
    private IdResolver idResolver;

    /** bot 自身 openid（READY 事件里拿到）。 */
    private volatile String selfId = "";

    /** ID 反查回调。 */
    public interface IdResolver {
        /** 配置形态群号 → openid（查不到返回原文）。 */
        String toOpenid(String groupId);
    }

    public WsGateway(QQOfficialWSClient wsClient, QQOfficialClient api) {
        this.wsClient = wsClient;
        this.api = api;
    }

    /** 设置 ID 反查器（主类在构造 idMapper 后注入）。 */
    public void setIdResolver(IdResolver resolver) {
        this.idResolver = resolver;
    }

    /** 配置形态群号 → openid。 */
    private String resolveOpenid(String groupId) {
        if (idResolver == null) {
            return groupId;
        }
        try {
            String openid = idResolver.toOpenid(groupId);
            return openid == null || openid.isEmpty() ? groupId : openid;
        } catch (Exception e) {
            return groupId;
        }
    }

    /** 设置 bot 自身 openid（由 READY 事件回调填充）。 */
    public void setSelfId(String selfId) {
        this.selfId = selfId == null ? "" : selfId;
    }

    @Override
    public String type() {
        return "ws";
    }

    @Override
    public boolean isConnected() {
        return wsClient.isConnected();
    }

    @Override
    public boolean supportsMemberList() {
        // 官方开放平台没有群成员列表接口
        return false;
    }

    @Override
    public void sendGroupMessage(String groupId, List<Segment> segments) {
        String content = toPlainText(segments);
        // groupId 可能是配置槽位号/虚拟号 → 翻回 openid 再调官方 API
        String openid = resolveOpenid(groupId);
        try {
            api.sendGroupMessage(openid, content, null, null);
        } catch (QQOfficialAPIError e) {
            throw new QQGatewayException(Lang.t("k.7c7d5f6439") + e.getMessage(), e);
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.7c7d5f6439") + e.getMessage(), e);
        }
    }

    @Override
    public void sendGroupFile(String groupId, String fileUrl, String fileName) {
        String openid = resolveOpenid(groupId);
        // 官方只接受 URL（腾讯服务器去拉）；GitHub 是 302 且国内不稳 →
        // 依次尝试「直链 → 原地址 → 加速镜像」
        // ws 网关没有 config 引用，这里用内置默认镜像
        java.util.List<String> candidates = com.kele.serverlink.util.DirectUrl
                .candidates(fileUrl, "https://ghproxy.net/,https://gh-proxy.com/");
        Exception last = null;
        for (int i = 0; i < candidates.size(); i++) {
            try {
                api.sendGroupMediaMessage(openid, 4, candidates.get(i), null, null, 1, true);
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        throw new QQGatewayException(Lang.t("k.3c3ffa6d4d")
                + (last == null ? Lang.t("k.3f93660270") : last.getMessage()), last);
    }

    @Override
    public void sendPrivateMessage(String userId, List<Segment> segments) {
        String content = toPlainText(segments);
        // userId 可能是虚拟用户号 → 翻回 openid（虚拟号即 openid 映射，
        // 非虚拟号形态直接透传）
        String openid = resolveOpenid(userId);
        try {
            api.sendUserMessage(openid, content, null, null);
        } catch (QQOfficialAPIError e) {
            throw new QQGatewayException(Lang.t("k.6082966350") + e.getMessage(), e);
        } catch (Exception e) {
            throw new QQGatewayException(Lang.t("k.6082966350") + e.getMessage(), e);
        }
    }

    @Override
    public List<String> getGroupMemberList(String groupId) {
        // 官方无此接口 → 明确返回空列表（supportsMemberList() 已告知调用方）
        return new ArrayList<>();
    }

    @Override
    public boolean setGroupCard(String groupId, String userId, String card) {
        // 官方无改群名片接口 → 明确返回 false
        return false;
    }

    @Override
    public String getSelfId() {
        return selfId;
    }

    /**
     * 消息段 → 官方纯文本。
     *
     * <p>官方群消息接口只接受 {@code content} 纯文本（富媒体走单独的
     * /files 上传 + msg_type=7）。这里把各段降级成可读的文本标记。
     */
    private static String toPlainText(List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            switch (s.type) {
                case "text":
                    sb.append(s.getText());
                    break;
                case "at":
                    sb.append("@").append(s.getTarget().isEmpty() ? Lang.t("k.dbfe283c72") : s.getTarget());
                    break;
                case "image":
                    sb.append(Lang.t("k.6bdfbe1875"));
                    break;
                case "face":
                    sb.append(Lang.t("k.131b8afd66"));
                    break;
                case "record":
                    sb.append(Lang.t("k.47d49e0cf2"));
                    break;
                case "video":
                    sb.append(Lang.t("k.78c6099829"));
                    break;
                case "reply":
                    break;
                default:
                    sb.append('[').append(s.type).append(']');
                    break;
            }
        }
        return sb.toString();
    }
}
