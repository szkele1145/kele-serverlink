package com.kele.serverlink.gateway;

import com.kele.serverlink.onebot.Segment;

import java.util.List;

/**
 * 聊天平台统一网关（v1.0.4 多通道架构）。
 *
 * <p><b>为什么从 QQGateway 抽象出这一层</b>
 * <p>----------------------
 * v1.0.3 只有 QQ 一个平台，{@link com.kele.serverlink.qq.QQGateway} 同时
 * 承担「平台身份」和「收发能力」两个职责。接入 Telegram / Discord 后，
 * 上层逻辑（消息路由、命令、绑定、白名单、投票、关键词）必须对
 * <b>QQ / TG / DC 三者行为完全一致</b> —— 否则就会出现「QQ 能绑、TG 不能绑」
 * 这类平台间不一致（历史上就因为「修了一边没修对称的另一边」反复出问题）。
 *
 * <p>所以本接口的契约是<b>平台无关</b>的：
 * <ul>
 *   <li>「群」= 会话（session）。QQ 是群，TG 是群组/频道，DC 是频道/线程。</li>
 *   <li>「群标识」= 该平台内的稳定 id（QQ 号 / TG chat_id / DC channel_id）。</li>
 *   <li>「用户标识」= 该平台内的稳定 id（QQ 号 / TG user_id / DC user_id）。</li>
 * </ul>
 *
 * <p><b>能力差异的处理</b>：各平台能力本来就不对称（DC 没有「群名片」，
 * TG 没有「撤回游戏内消息」）。本接口采取「<b>能做什么就做什么，不能做就
 * 明确报不支持</b>」的策略 —— 而不是让上层用 {@code if (platform == ...)}
 * 分叉，那会重新引入平台间的不一致。
 */
public interface ChatGateway {

    /** 平台标识（QQ / Telegram / Discord）。用于绑定系统分组、语言分组、配置路径。 */
    String platform();

    /** 网关类型标识（onebot / ws / telegram / discord）。 */
    String type();

    /** 是否已连接。 */
    boolean isConnected();

    /** 是否支持获取群成员列表。 */
    boolean supportsMemberList();

    /**
     * 发送群消息。
     *
     * @param groupId  群标识（QQ 号 / TG chat_id / DC channel_id）
     * @param segments 消息段
     * @throws ChatGatewayException 发送失败
     */
    void sendGroupMessage(String groupId, List<Segment> segments);

    /**
     * 发送私聊消息。
     *
     * @param userId   用户标识（QQ 号 / TG user_id / DC user_id）
     * @param segments 消息段
     * @throws ChatGatewayException 发送失败
     */
    void sendPrivateMessage(String userId, List<Segment> segments);

    /**
     * 发文件到群。
     *
     * <p>默认实现直接抛 {@link UnsupportedOperationException} —— 上层捕获后
     * 回退成「把下载链接发出来」，保证任何模式下用户都能拿到文件地址。
     */
    default void sendGroupFile(String groupId, String fileUrl, String fileName) {
        throw new UnsupportedOperationException("该平台不支持发文件：" + platform());
    }

    /**
     * 获取群成员列表。
     *
     * @return 成员标识列表；不支持时返回空列表
     */
    List<String> getGroupMemberList(String groupId);

    /**
     * 修改群名片（DC 没有此概念 → 抛不支持）。
     *
     * @return 是否成功
     */
    boolean setGroupCard(String groupId, String userId, String card);

    /** 获取机器人自身标识（QQ 号 / TG bot id / DC bot id）。 */
    String getSelfId();

    /** 网关层异常（连接失败、协议错误、限额等）。 */
    class ChatGatewayException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ChatGatewayException(String message) {
            super(message);
        }

        public ChatGatewayException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
