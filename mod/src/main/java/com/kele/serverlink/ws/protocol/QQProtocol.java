package com.kele.serverlink.ws.protocol;

/**
 * QQ 官方开放平台 WebSocket 协议常量。
 *
 * <p>协议文档：
 * <a href="https://bot.q.qq.com/wiki/develop/api-v2/dev-prepare/event-emit/websocket.html">
 * WebSocket 方式</a>
 */
public final class QQProtocol {

    private QQProtocol() {
    }

    /** 默认网关地址（{@code /gateway} 取不到时兜底）。 */
    public static final String DEFAULT_WSS = "wss://api.sgroup.qq.com/websocket/";

    // ---- op 码 -------------------------------------------------------- //

    /** 服务端 → 客户端：事件推送（{@code t}=事件类型，{@code s}=序列号）。 */
    public static final int OP_DISPATCH = 0;
    /** 客户端 → 服务端：心跳；服务端回 {@code op:11} ACK。 */
    public static final int OP_HEARTBEAT = 1;
    /** 客户端 → 服务端：鉴权（token, intents, shard）。 */
    public static final int OP_IDENTIFY = 2;
    /** 客户端 → 服务端：恢复会话（session_id + seq）。 */
    public static final int OP_RESUME = 6;
    /** 服务端 → 客户端：要求断开重连（换 wss 地址）。 */
    public static final int OP_RECONNECT = 7;
    /** 服务端 → 客户端：会话失效（{@code d=false} 时需重新 Identify）。 */
    public static final int OP_INVALID_SESSION = 9;
    /** 服务端 → 客户端：连接建立后下发（含 heartbeat_interval）。 */
    public static final int OP_HELLO = 10;
    /** 服务端 → 客户端：心跳确认。 */
    public static final int OP_HEARTBEAT_ACK = 11;

    // ---- intents 位 --------------------------------------------------- //
    //
    // 注意：GROUP_AT_MESSAGE_CREATE / C2C_MESSAGE_CREATE / FRIEND_* /
    // GROUP_ADD_ROBOT 等**全部**属于 GROUP_AND_C2C_EVENT (1<<25)，
    // 需在开放平台开通「QQ群 / QQ单聊」能力后才会下发。

    /** 频道信息（基础默认）。 */
    public static final int INTENT_GUILDS = 1;
    /** 频道成员（基础默认）。 */
    public static final int INTENT_GUILD_MEMBERS = 1 << 1;
    /** 频道消息（私域）。 */
    public static final int INTENT_GUILD_MESSAGES = 1 << 9;
    /** 频道私信。 */
    public static final int INTENT_DIRECT_MESSAGE = 1 << 12;
    /** ★ 群/单聊事件（群 @消息、全量群消息、C2C、好友、机器人进出群）。 */
    public static final int INTENT_GROUP_AND_C2C_EVENT = 1 << 25;
    /** 交互事件。 */
    public static final int INTENT_INTERACTION = 1 << 26;
    /** 消息审核。 */
    public static final int INTENT_MESSAGE_AUDIT = 1 << 27;
    /** 频道 @消息（公域，基础默认）。 */
    public static final int INTENT_PUBLIC_GUILD_MESSAGES = 1 << 30;

    // ---- 关闭码 ------------------------------------------------------- //
    //
    //   4001 无效的 opcode          → 不可重试
    //   4002 无效的 payload         → 不可重试
    //   4006 无效的 session id      → 需重新 Identify
    //   4007 seq 错误               → 需重新 Identify
    //   4008 发送 payload 过快      → 可 Resume / Identify
    //   4009 连接过期               → 可 Resume / Identify
    //   4010 无效的 shard           → 不可重试
    //   4011 需处理的 guild 过多    → 不可重试
    //   4012 无效的 version         → 不可重试
    //   4013 无效的 intent          → 不可重试
    //   4014 intent 无权限          → 不可重试（等用户开通能力）
    //   4900~4913 内部错误          → 需重新 Identify
    //   4914 机器人已下架（仅沙箱） → 不可连接
    //   4915 机器人已封禁           → 不可连接

    /**
     * **必须清空 session_id/last_seq 的码**。
     *
     * <p>带失效 session 去 Resume 会被服务端反复拒绝，导致机器人永久离线
     * （每次重连都拿旧 session 撞墙）。
     */
    public static boolean isClearSessionCode(int code) {
        // 4006/4007：session 已失效，Resume 必被拒 → 清掉直接 Identify。
        //
        // 4008（发送过快）/4009（连接过期）**不清 session**：协议上这两类
        // 官方允许 Resume，清掉就意味着断点之后的事件永远不会补发
        // （挂机十几分钟必现 4009，期间的群消息全丢）。
        // 先试 Resume，若真被拒会收到 op:9 d=false —— 那条路径会清 session
        // 再走 Identify，有明确终止条件，不会死循环。
        if (code == 4006 || code == 4007) {
            return true;
        }
        return code >= 4900 && code <= 4913;
    }

    /**
     * **不可重连**（重连必然再被拒，只会刷屏）：需要人工介入修配置/权限/账号。
     */
    public static boolean isFatalCloseCode(int code) {
        return code == 4001 || code == 4002
                || code == 4010 || code == 4011 || code == 4012 || code == 4013
                || code == 4014
                || code == 4914 || code == 4915;
    }

    /** 鉴权类：token/appid 错误，重连无意义。 */
    public static boolean isAuthCloseCode(int code) {
        return code == 4010 || code == 4011 || code == 4012 || code == 4013;
    }

    /** 已下架 / 已封禁：官方明确「不可以连接」→ 停止重连。 */
    public static boolean isBannedCode(int code) {
        return code == 4914 || code == 4915;
    }
}
