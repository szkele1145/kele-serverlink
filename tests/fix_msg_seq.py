# -*- coding: utf-8 -*-
"""修 msg_seq 管理：按 msg_id 独立计数，用满 5 次切主动消息。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\qq\EmbeddedGensokyo.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 替换 nextSeq 为按会话/按 msg_id 的计数器
rep('''    private int nextSeq() {
        lastMsgSeq = lastMsgSeq % 5 + 1;
        return lastMsgSeq;
    }''',
    '''    /**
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
                LOGGER.warn("[内置转接] 同一 msg_id 已回复 5 次（官方上限），本条改发主动消息");
                return null;
            }
            seqBySession.put(sessionKey, used);
            return used;
        }
    }''', "nextSeqFor")

# 2) 群消息发送处
rep('''        JsonObject resp = api.sendGroupMessage(openid, content, takeMessageId(openid), nextSeq());''',
    '''        String replyMsgId = takeMessageId(openid);
        Integer replySeq = nextSeqFor(openid, replyMsgId);
        if (replySeq == null) {
            replyMsgId = null;   // 被动回复次数用尽 → 主动消息
        }
        JsonObject resp = api.sendGroupMessage(openid, content, replyMsgId, replySeq);''',
    "group send seq")

# 3) 私聊发送处
rep('''        JsonObject resp = api.sendUserMessage(openid, content,
                takeMessageId("c2c:" + openid), nextSeq());''',
    '''        String c2cKey = "c2c:" + openid;
        String replyMsgId = takeMessageId(c2cKey);
        Integer replySeq = nextSeqFor(c2cKey, replyMsgId);
        if (replySeq == null) {
            replyMsgId = null;
        }
        JsonObject resp = api.sendUserMessage(openid, content, replyMsgId, replySeq);''',
    "private send seq")

# 4) 字段：替换 lastMsgSeq
rep('''    /** 被动回复的 msg_seq 计数（1–5 循环，官方要求同一 msg_id 递增）。 */
    private int lastMsgSeq;''',
    '''    /** msg_seq 管理：会话 → 当前 seq 属于哪个 msg_id、已用到第几。 */
    private final Object seqLock = new Object();
    private final java.util.Map<String, String> seqOwnerMsgId =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Integer> seqBySession =
            new java.util.concurrent.ConcurrentHashMap<>();''', "seq fields")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
