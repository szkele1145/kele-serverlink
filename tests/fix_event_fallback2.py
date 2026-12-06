# -*- coding: utf-8 -*-
"""精确修复：event_id 回复被拒 → 改发主动消息重试。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

# ---------- 1) QQReplyPool 加 dropEvent ----------
p = R + r"\ws\QQReplyPool.java"
t = io.open(p, encoding="utf-8").read()
if "public void dropEvent" not in t:
    idx = t.find("    public String takeEvent(")
    assert idx > 0, "takeEvent anchor"
    # 往前找到该方法的 javadoc 开头
    doc = t.rfind("    /**", 0, idx)
    insert_at = doc if doc > 0 else idx
    method = '''    /**
     * 从池里移除某个 event_id（官方拒绝回复时调用）。
     *
     * <p>event_id 的回复窗口比 msg_id 更严格（事件过期/类型不支持就不能回复），
     * 被拒后如果留在池里会被反复取出、反复失败，每次都白跑一次 HTTP。
     */
    public void dropEvent(String poolKey, String eventId) {
        if (poolKey == null || eventId == null || eventId.isEmpty()) {
            return;
        }
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(poolKey);
            if (pool == null) {
                return;
            }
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

'''
    t = t[:insert_at] + method + t[insert_at:]
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("ok: dropEvent")
else:
    print("skip: dropEvent exists")

# ---------- 2) QQOfficialClient：三处发送都走 fallback ----------
p2 = R + r"\ws\QQOfficialClient.java"
t2 = io.open(p2, encoding="utf-8").read()
o2 = t2

# 2a) 群消息
old_group = '''            String eventId = replyPool.takeEvent(groupOpenid);'''
new_group = '''            String eventId = replyPool.takeEvent(groupOpenid);
            lastEventIdUsed = eventId;'''
# 用局部变量记录会更麻烦；改成在 request 调用处包一层，识别 payload 里的 event_id
# 这里只需要把三处 request 换成 sendWithEventFallback
t2 = t2.replace(
    '''        return request("POST", "/v2/groups/" + groupOpenid + "/messages", payload);''',
    '''        return sendWithEventFallback("/v2/groups/" + groupOpenid + "/messages",
                payload, groupOpenid);''', 1)

t2 = t2.replace(
    '''        return request("POST", "/v2/users/" + userOpenid + "/messages", payload);''',
    '''        return sendWithEventFallback("/v2/users/" + userOpenid + "/messages",
                payload, "c2c:" + userOpenid);''', 1)

# 2b) sendMedia 里的 request
t2 = t2.replace(
    '''        return request("POST", path, payload);''',
    '''        return sendWithEventFallback(path, payload, poolKey);''', 1)

# 2c) 新增方法（放在 sendMedia 之前）
anchor = '''    private JsonObject sendMedia(String path, String poolKey, String fileInfo,'''
impl = '''    /**
     * 发送消息；若因 {@code event_id} 不可回复而失败，自动改发主动消息重试。
     *
     * <p>官方错误 <b>40034027</b>「请求参数 event_id 对应事件不能回复消息」：
     * event_id 的回复窗口比 msg_id 更严格（事件过期或类型不支持就不能回复）。
     * 之前直接把这个错误抛给上层 → 消息丢失（真机看到
     * 「发送群消息失败: [400/40034027] ...」）。
     *
     * <p>处理：把该 event_id 从池里删掉（避免反复取出反复失败），
     * 去掉 payload 里的 event_id 后**重试一次**（等价于主动消息）。
     */
    private JsonObject sendWithEventFallback(String path, JsonObject payload, String poolKey) {
        try {
            return request("POST", path, payload);
        } catch (QQOfficialAPIError e) {
            if (!payload.has("event_id") || !isEventReplyRejected(e)) {
                throw e;
            }
            String badEventId = payload.get("event_id").isJsonNull()
                    ? null : payload.get("event_id").getAsString();
            LOGGER.warn("[QQ官方] event_id 回复被拒（{}），改发主动消息重试", e.apiMessage);
            payload.remove("event_id");
            if (badEventId != null) {
                replyPool.dropEvent(poolKey, badEventId);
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

''' + '''    private JsonObject sendMedia(String path, String poolKey, String fileInfo,'''
if anchor in t2 and "sendWithEventFallback" not in t2:
    t2 = t2.replace(anchor, impl, 1)
    print("ok: sendWithEventFallback")

if t2 != o2:
    io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
    print("written client")

print("---- done ----")
