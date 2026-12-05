package com.gugubot.kele.qq;

import com.gugubot.kele.onebot.Segment;

import java.util.List;

/**
 * QQ 网关统一门面。
 *
 * <p><b>为什么要有这一层</b>
 * <p>--------------------
 * 两种接入方式（onebot / ws）的底层协议完全不同，但<b>对外表现必须完全
 * 一致</b>：同样的绑定命令、同样的转发格式、同样的权限判定、同样的错误
 * 提示。上层逻辑（消息路由、命令、绑定、白名单）如果直接依赖具体实现，
 * 就会出现「onebot 模式能绑、ws 模式不能绑」这类不一致 —— 历史上就因为
 * 「修了一边没修对称的另一边」反复出问题。
 *
 * <p>所以上层只依赖本接口，两个实现各自适配：
 * <ul>
 *   <li>{@link OneBotGateway}：OneBot v11（gensokyo / NapCat / Lagrange…）</li>
 *   <li>{@link WsGateway}：QQ 官方开放平台 WS</li>
 * </ul>
 *
 * <p><b>能力差异的处理</b>
 * <p>------------------
 * 两个后端的能力本来就不完全对称（官方平台没有成员列表接口、没有真实
 * QQ 号）。本接口采取「<b>能做什么就做什么，不能做就明确报不支持</b>」
 * 的策略 —— 而不是让上层用 {@code if (mode == ...)} 分叉，那会重新引入
 * 模式间的不一致。
 */
public interface QQGateway {

    /** 网关类型标识。 */
    String type();

    /** 是否已连接。 */
    boolean isConnected();

    /** 是否支持获取群成员列表。 */
    boolean supportsMemberList();

    /**
     * 发送群消息。
     *
     * @param groupId  群标识（onebot: 群号；ws: group_openid）
     * @param segments 消息段
     * @throws QQGatewayException 发送失败
     */
    void sendGroupMessage(String groupId, List<Segment> segments);

    /**
     * 发送私聊消息。
     *
     * @param userId   用户标识（onebot: QQ 号；ws: user_openid）
     * @param segments 消息段
     * @throws QQGatewayException 发送失败
     */
    void sendPrivateMessage(String userId, List<Segment> segments);

    /**
     * 获取群成员列表。
     *
     * @param groupId 群标识
     * @return 成员标识列表；不支持时返回空列表
     */
    List<String> getGroupMemberList(String groupId);

    /**
     * 修改群名片。
     *
     * @param groupId 群标识
     * @param userId  用户标识
     * @param card    新名片
     * @return 是否成功
     */
    boolean setGroupCard(String groupId, String userId, String card);

    /**
     * 获取机器人自身标识（onebot: QQ 号；ws: bot 的 openid）。
     *
     * @return 标识；取不到返回空串
     */
    String getSelfId();

    /** 网关层异常（连接失败、协议错误、限额等）。 */
    class QQGatewayException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public QQGatewayException(String message) {
            super(message);
        }

        public QQGatewayException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
