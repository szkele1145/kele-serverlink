# -*- coding: utf-8 -*-
"""修复：事件线程内的 sendToGroup/sendToUser 全部异步化（不阻塞事件流水 + 分区保序）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) sendToUser 改 boolean
rep('''    private void sendToUser(String userId, String message) {''',
    '''    private boolean sendToUser(String userId, String message) {''', "sendToUser signature")

# 2) 新增 asyncReply（放在 sendToGroup 之前）
rep('''    private boolean sendToGroup(String groupId, String message) {''',
    '''    /**
     * 异步回复（按会话分区）。
     *
     * <p>QQ 消息处理跑在**单线程事件执行器**上，里面同步发 HTTP（最长 15s
     * 超时）会把整条事件流水卡住 —— 其后所有群的消息排队，队列一满就开始
     * 丢消息（审查 A1/B2）。所以事件线程里一律用本方法，把发送丢到
     * {@code ioFor} 分区：同群/同用户 FIFO（msg_seq 与顺序都安全），跨群并行。
     */
    private void asyncReply(boolean isGroup, String groupId, String userId, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String key = isGroup ? groupId : ("c2c:" + userId);
        ioFor(key).execute(() -> {
            try {
                boolean ok = isGroup ? sendToGroup(groupId, text) : sendToUser(userId, text);
                if (ok) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            } catch (Exception e) {
                sentFail.incrementAndGet();
                LOGGER.warn("[Kele] 回复发送失败: {}", e.toString());
            }
        });
    }

    private boolean sendToGroup(String groupId, String message) {''', "asyncReply helper")

# 3) 四处调用改 asyncReply
rep('''                if (isGroup) {
                    sendToGroup(groupId, notice);
                } else {
                    sendToUser(userId, notice);
                }
                return;''',
    '''                asyncReply(isGroup, groupId, userId, notice);
                return;''', "banword reply")

rep('''                if (isGroup) {
                    sendToGroup(groupId, hit[1]);
                } else {
                    sendToUser(userId, hit[1]);
                }''',
    '''                asyncReply(isGroup, groupId, userId, hit[1]);''', "keyword reply")

# 4) sendToUser 内部：补返回值 + 统计
p = P
seg_start = t.find("private boolean sendToUser(String userId, String message) {")
seg_end = t.find("\n    }", seg_start)
body = t[seg_start:seg_end]
# 未连接 return → return false；结尾补 return true
body2 = body.replace('''            LOGGER.warn("[Kele] QQ 未连接，消息未送达用户 {}", userId);
            return;''', '''            LOGGER.warn("[Kele] QQ 未连接，消息未送达用户 {}", userId);
            return false;''')
body2 = body2.replace('''            LOGGER.warn("[Kele] 发送到用户 {} 失败: {}", userId, e.toString());
        }''', '''            LOGGER.warn("[Kele] 发送到用户 {} 失败: {}", userId, e.toString());
            return false;
        }
        return true;''')
if body2 != body:
    t = t[:seg_start] + body2 + t[seg_end:]
    print("  ok: sendToUser returns boolean")
else:
    print("  !! MISS: sendToUser body")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("---- phase done ----")
