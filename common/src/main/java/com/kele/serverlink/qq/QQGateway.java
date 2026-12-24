package com.kele.serverlink.qq;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.onebot.Segment;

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
 *   <li>{@link OneBotGateway}：OneBot v11（NapCat / Lagrange 等实现）</li>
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
public interface QQGateway extends com.kele.serverlink.gateway.ChatGateway {

    /** 网关类型标识。 */
    @Override
    String type();

    /** 是否已连接。 */
    @Override
    boolean isConnected();

    /** 是否支持获取群成员列表。 */
    @Override
    boolean supportsMemberList();

    /**
     * 发送群消息。
     *
     * @param groupId  群标识（onebot: 群号；ws: group_openid）
     * @param segments 消息段
     * @throws QQGatewayException 发送失败
     */
    @Override
    void sendGroupMessage(String groupId, List<Segment> segments);

    /**
     * 发送私聊消息。
     *
     * @param userId   用户标识（onebot: QQ 号；ws: user_openid）
     * @param segments 消息段
     * @throws QQGatewayException 发送失败
     */
    @Override
    void sendPrivateMessage(String userId, List<Segment> segments);

    /**
     * 发文件到群。
     *
     * <p>两种模式的通道不同，但语义一致：
     * <ul>
     *   <li>OneBot：{@code upload_group_file}（NapCat / Lagrange 支持 URL）</li>
     *   <li>官方：富媒体接口（先 upload 拿 file_info，再发 msg_type=7）</li>
     * </ul>
     *
     * <p>默认实现直接抛 {@link UnsupportedOperationException} —— 上层捕获后
     * 回退成「把下载链接发出来」，保证任何模式下用户都能拿到文件地址。
     *
     * @param groupId  群标识
     * @param fileUrl  文件直链（官方是让服务器去拉，所以必须是可公开访问的 URL）
     * @param fileName 展示用文件名
     * @throws QQGatewayException 发送失败
     */
    @Override
    default void sendGroupFile(String groupId, String fileUrl, String fileName) {
        throw new UnsupportedOperationException(Lang.t("k.6939e34731"));
    }

    /**
     * 获取群成员列表。
     *
     * @param groupId 群标识
     * @return 成员标识列表；不支持时返回空列表
     */
    @Override
    List<String> getGroupMemberList(String groupId);

    /**
     * 修改群名片。
     *
     * @param groupId 群标识
     * @param userId  用户标识
     * @param card    新名片
     * @return 是否成功
     */
    @Override
    boolean setGroupCard(String groupId, String userId, String card);

    /**
     * 获取机器人自身标识（onebot: QQ 号；ws: bot 的 openid）。
     *
     * @return 标识；取不到返回空串
     */
    @Override
    String getSelfId();

    /** QQ 平台标识（绑定系统分组、语言分组用）。 */
    @Override
    default String platform() {
        return "QQ";
    }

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
