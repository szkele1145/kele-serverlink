# -*- coding: utf-8 -*-
"""批量修复：心跳循环根因 + 审查发现的 7 个真 bug。"""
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


# ============ 1. QQOfficialWSClient：心跳循环两大根因 ============
edit(r"ws\QQOfficialWSClient.java", [
    # 1a) connectOnce：握手后检查 stopping；onOpen 里先装 holder 让 disconnect 能打断
    ('''                .get();
        socketHolder.set(ws);
        closed.await();
    }''',
     '''                .get();
        // **握手窗口检查**：buildAsync 最长 15s，期间 disconnect() 只能 abort
        // holder 里已有的 socket。若这里不检查 stopping，握手成功后旧连接会
        // 装进 holder 继续收事件 → 与重连后的新连接并存 → 官方踢旧连接 →
        // 「掉线→重连→再掉线」循环（真机现象）。
        if (stopping.get()) {
            LOGGER.info("[QQ官方] 握手完成但已请求停止，关闭连接");
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
            closed.countDown();
            return;
        }
        socketHolder.set(ws);
        closed.await();
    }''', "connectOnce stopping check"),

    # 1b) lastSeq 收到即记（接收线程），处理线程只推进 ackedSeq
    ('''            if (dispatchExecutor == null || stopping.get()) {
                return;
            }
            try {
                dispatchExecutor.execute(() -> {
                    try {
                        handleDispatch(data);''',
     '''            if (dispatchExecutor == null || stopping.get()) {
                return;
            }
            // **收到即记 seq**（接收线程）：心跳的 d 要「客户端收到的最新 s」。
            // 之前在 handleDispatch（处理线程）里记，队列一堵 lastSeq 就落后
            // 于真实接收进度 → 官方认为客户端掉线 → op:7 强制重连 → 循环。
            Integer seqNow = null;
            if (data.has("s") && data.get("s").isJsonPrimitive()) {
                try {
                    seqNow = data.get("s").getAsInt();
                } catch (Exception ignored) {
                }
            }
            if (seqNow != null) {
                lastSeq = seqNow;
            }
            final Integer seqForHandle = seqNow;
            try {
                dispatchExecutor.execute(() -> {
                    try {
                        handleDispatch(data, seqForHandle);''', "lastSeq received-time"),

    # 1c) handleDispatch 签名改为接收已解析的 seq
    ('''    private void handleDispatch(JsonObject data) throws Exception {
        Integer seq = null;
        if (data.has("s") && data.get("s").isJsonPrimitive()) {
            try {
                seq = data.get("s").getAsInt();
            } catch (Exception ignored) {
                seq = null;
            }
        }
        // 收到即记：心跳包 d 要的是「客户端收到的最新 s」，与处理是否完成无关
        if (seq != null) {
            lastSeq = seq;
        }''',
     '''    /** 处理事件（seq 已在接收线程记入 lastSeq，这里只负责业务与 ackedSeq）。 */
    private void handleDispatch(JsonObject data, Integer seq) throws Exception {''',
     "handleDispatch signature"),
])

# ============ 2. IdMapper：userRev 反向表（私聊发送全挂的根因） ============
edit(r"ws\IdMapper.java", [
    # 2a) 字段
    ('''    /** 群虚拟号反向表（虚拟号 → openid）。 */''',
     '''    /** 用户虚拟号反向表（虚拟号 → openid），toOpenid 用。 */
    private final java.util.Map<String, String> userRev =
            new java.util.HashMap<>();
    /** 群虚拟号反向表（虚拟号 → openid）。 */''', "userRev field"),
])

# 找到群字段声明的准确文本再补
p = R + r"\ws\IdMapper.java"
t = io.open(p, encoding="utf-8").read()
if "userRev" not in t:
    # 退路：插在 groupRev 声明前
    i = t.find("private final java.util.Map<String, String> groupRev")
    if i > 0:
        s = t.rfind(chr(10), 0, t.rfind(chr(10), 0, i)) + 1
        t = t[:s] + '''    /** 用户虚拟号反向表（虚拟号 → openid），toOpenid 用。 */
    private final java.util.Map<String, String> userRev =
            new java.util.HashMap<>();
''' + t[s:]
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)
        print("  ok: userRev field (fallback)")

t = io.open(p, encoding="utf-8").read()
edit(r"ws\IdMapper.java", [
    # 2b) toVirtualUser 维护反向表
    ('''            userVirtual.put(openid, virtual);
            save();
            LOGGER.info("[ID映射] 用户 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''',
     '''            userVirtual.put(openid, virtual);
            userRev.put(virtual, openid);
            save();
            LOGGER.info("[ID映射] 用户 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''', "toVirtualUser rev"),

    # 2c) toOpenid 查反向表
    ('''            openid = userVirtual.get(virtual);
            return openid == null ? virtual : openid;''',
     '''            openid = userRev.get(virtual);
            return openid == null ? virtual : openid;''', "toOpenid userRev"),

    # 2d) load() 重建反向表
    ('''            fill(root, "user_map", userVirtual);''',
     '''            fill(root, "user_map", userVirtual);
            // 由正向表重建反向表（与群映射同款）
            userRev.clear();
            for (java.util.Map.Entry<String, String> e : userVirtual.entrySet()) {
                userRev.put(e.getValue(), e.getKey());
            }''', "load rebuild userRev"),
])

print("---- phase 1 done ----")
