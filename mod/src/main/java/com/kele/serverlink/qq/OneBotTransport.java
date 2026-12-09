package com.kele.serverlink.qq;

import com.kele.serverlink.util.Lang;

import com.google.gson.JsonObject;
import com.kele.serverlink.onebot.Segment;

import java.util.List;

/**
 * OneBot v11 传输层接口。
 *
 * <p>上层（{@link OneBotGateway}）只依赖这个接口，从而让「连外部 OneBot 服务端」
 * 与「内置官方转接器」共用同一套 OneBot 语义：
 *
 * <pre>
 *   上层 onebot 逻辑
 *        ↓ (List&lt;Segment&gt; / 动作)
 *   OneBotTransport
 *        ├─ OneBotClient      → WebSocket → 外部 OneBot 服务端（NapCat/Lagrange/gensokyo）
 *        └─ EmbeddedGensokyo  → 进程内转换 → QQ 官方 WS/REST
 * </pre>
 *
 * <p>方法返回 OneBot 风格的响应 JSON（{@code {"status":"ok","retcode":0,"data":...}}），
 * 两种实现保持一致，上层不需要区分。
 */
public interface OneBotTransport {

    /** 是否已连接/可用。 */
    boolean isConnected();

    /** 发送群消息。 */
    JsonObject sendGroupMessage(String groupId, List<Segment> segments);

    /** 发送私聊消息。 */
    JsonObject sendPrivateMessage(String userId, List<Segment> segments);

    /** 发送群临时会话消息。 */
    JsonObject sendTempMessage(String groupId, String userId, List<Segment> segments);

    /** 群成员列表。 */
    JsonObject getGroupMemberList(String groupId);

    /** 机器人自身信息（user_id / nickname）。 */
    JsonObject getLoginInfo();

    /** 设置群名片。 */
    JsonObject setGroupCard(String groupId, String userId, String card);

    /** 群公告。 */
    JsonObject sendGroupNotice(String groupId, String content);

    /**
     * 上传文件到群。
     *
     * <p>两个实现通道不同但语义一致：
     * <ul>
     *   <li>{@code OneBotClient}：发 onebot v11 的 {@code upload_group_file}
     *       （NapCat / Lagrange 支持 file 传 URL）</li>
     *   <li>{@code EmbeddedGensokyo}：走官方富媒体（先 upload 拿 file_info，
     *       再发 msg_type=7）</li>
     * </ul>
     *
     * <p>默认抛 {@link UnsupportedOperationException}，上层捕获后回退成
     * 「把下载链接发到群里」，保证任何模式下用户都拿得到地址。
     *
     * @param groupId  群标识
     * @param fileUrl  文件直链
     * @param fileName 展示文件名
     */
    default JsonObject uploadGroupFile(String groupId, String fileUrl, String fileName) {
        throw new UnsupportedOperationException(Lang.t("k.eda450712b"));
    }
}
