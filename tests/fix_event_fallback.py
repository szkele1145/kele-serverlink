# -*- coding: utf-8 -*-
"""event_id 回复被拒（40034027）→ 去掉 event_id 改发主动消息重试。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# 1) QQReplyPool：支持把失效的 event_id 从池里删掉
edit(r"ws\QQReplyPool.java", [
    ('''    /** 取最新的 event_id（事件 id 用于被动回复，不占主动消息额度）。''',
     '''    /**
     * 从池里移除某个 event_id（回复被官方拒绝时调用）。
     *
     * <p>官方对 event_id 回复有时效/类型限制，被拒（40034027）后如果留在池里
     * 会被反复取出、反复失败，每次都白跑一次 HTTP。
     */
    public void dropEvent(String groupOpenid, String eventId) {
        if (groupOpenid == null || eventId == null || eventId.isEmpty()) {
            return;
        }
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            if (pool == null) {
                return;
            }
            // eventId 存在 Entry 里，按值找
            String found = null;
            for (Map.Entry<String, Entry> e : pool.entrySet()) {
                if (eventId.equals(e.getValue().eventId)) {
                    found = e.getKey();
                    break;
                }
            }
            if (found != null) {
                pool.remove(found);
            }
        }
    }

    /** 取最新的 event_id（事件 id 用于被动回复，不占主动消息额度）。''',
     "dropEvent"),
])

# 2) QQOfficialClient：统一的「event 回复被拒自动重试」
edit(r"ws\QQOfficialClient.java", [
    ('''        JsonObject payload = new JsonObject();
        payload.addProperty("msg_type", MSG_TYPE_TEXT);
        payload.addProperty("content", content);
        if (useMsgId != null && !useMsgId.isEmpty()) {
            payload.addProperty("msg_id", useMsgId);
            if (useSeq != null) {
                payload.addProperty("msg_seq", useSeq);
            }
        } else {
            // msg_id 通道用尽 → 用 event_id 走备用通道
            String eventId = replyPool.takeEvent(groupOpenid);
            if (eventId != null && !eventId.isEmpty()) {
                payload.addProperty("event_id", eventId);
            }
        }
        return request("POST", "/v2/groups/" + groupOpenid + "/messages", payload);''',
     '''        JsonObject payload = new JsonObject();
        payload.addProperty("msg_type", MSG_TYPE_TEXT);
        payload.addProperty("content", content);
        String usedEventId = null;
        if (useMsgId != null && !useMsgId.isEmpty()) {
            payload.addProperty("msg_id", useMsgId);
            if (useSeq != null) {
                payload.addProperty("msg_seq", useSeq);
            }
        } else {
            // msg_id 通道用尽 → 尝试 event_id 备用通道
            usedEventId = replyPool.takeEvent(groupOpenid);
            if (usedEventId != null && !usedEventId.isEmpty()) {
                payload.addProperty("event_id", usedEventId);
            }
        }
        return sendWithEventFallback("/v2/groups/" + groupOpenid + "/messages",
                payload, groupOpenid, usedEventId);''', "group send fallback"),
])

# 3) 新增 sendWithEventFallback + 判定方法
p = R + r"\ws\QQOfficialClient.java"
t = io.open(p, encoding="utf-8").read()
anchor = '''    /** 上传并发送富媒体消息。 */'''
impl = '''    /**
     * 发送消息；若因为 {@code event_id} 不可回复而失败，自动改发主动消息重试。
     *
     * <p>官方错误 40034027「请求参数 event_id 对应事件不能回复消息」：
     * event_id 的回复窗口比 msg_id 更严格（事件过期或类型不支持就不能回复）。
     * 之前的实现直接把这个错误抛给上层 → 消息丢失（真机看到
     * 「发送群消息失败: [400/40034027] ...」）。
     *
     * <p>处理：把该 event_id 从池里删掉（避免反复取出反复失败），
     * 去掉 payload 里的 event_id 后**重试一次**（即主动消息）。
     */
    private JsonObject sendWithEventFallback(String path, JsonObject payload,
                                             String poolKey, String usedEventId) {
        try {
            return request("POST", path, payload);
        } catch (QQOfficialAPIError e) {
            if (!payload.has("event_id") || !isEventReplyRejected(e)) {
                throw e;
            }
            LOGGER.warn("[QQ官方] event_id 回复被拒（{}），改发主动消息重试",
                    e.apiMessage);
            payload.remove("event_id");
            if (usedEventId != null) {
                replyPool.dropEvent(poolKey, usedEventId);
            }
            return request("POST", path, payload);
        }
    }

    /** 是否是「event_id 不能回复」这类错误。 */
    private static boolean isEventReplyRejected(QQOfficialAPIError e) {
        if (e.code == 40034027) {
            return true;
        }
        String msg = e.apiMessage == null ? "" : e.apiMessage;
        return msg.contains("event_id") && msg.contains("不能回复");
    }

    /** 上传并发送富媒体消息。 */'''
if anchor in t and "sendWithEventFallback" not in t:
    t = t.replace(anchor, impl, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: sendWithEventFallback")
else:
    print("  !! MISS: anchor or exists")

print("---- event fallback done ----")
