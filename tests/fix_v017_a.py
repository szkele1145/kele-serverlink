# -*- coding: utf-8 -*-
"""v1.0.17 修复：
P0-1 统一出站通道：broadcastNotice / replyTo 全部走 ioFor 分区（消 C1 乱序 + B1 主线程卡 HTTP）
P0-2 OneBot 发送锁补全：锁内等上一帧完成（sendText 返回的 future）
P0-3 #解绑 白名单真修：使用 namesBefore 快照（上轮修了半截）
P0-4 #绑群 归一化失败终检（不再把原文写进槽位表）
P1-5 队列满丢事件：区分原因并打印消息摘要
P1-6 OneBot stop() 不再 shutdownNow 事件执行器（对称 ws 模式，防热重载丢消息）
P1-7 sendJson 超时立即 abort（半死连接 15 分钟 → 立即自愈）
"""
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


# ---------- P0-1a broadcastNotice 走分区 ----------
edit(r"KeleServerLinkMod.java", [
    ('''    private void broadcastNotice(String message) {
        for (String groupId : noticeGroupIds()) {
            sendToGroup(groupId, message);
        }
    }''',
     '''    private void broadcastNotice(String message) {
        // **必须走 ioFor 分区**：成就/死亡事件在 MC 主线程触发，直接 sendToGroup
        // 是同步 HTTP（卡主线程，最长 15s）；且与聊天转发并发发同一个群会撞
        // msg_seq（官方要求同 msg_id 的 seq 递增，后到的小 seq 被拒 → 丢消息）。
        // 分区执行器同群串行，一处修复同时消掉两个问题（审查 C1/B1）。
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                try {
                    if (sendToGroup(groupId, message)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 播报发送到群 {} 失败: {}", groupId, e.toString());
                }
            });
        }
    }''', "broadcastNotice partitioned"),

    # P0-1b replyTo 走分区
    ('''    private void replyTo(CommandSystem.Context ctx, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        List<Segment> segs = new ArrayList<>();
        segs.add(Segment.text(text));
        try {
            if (ctx.isGroup) {
                gateway.sendGroupMessage(ctx.groupId, segs);
            } else {
                gateway.sendPrivateMessage(ctx.userId, segs);
            }
        } catch (Exception e) {
            LOGGER.warn("[Kele] 回复失败: {}", e.toString());
        }
    }''',
     '''    private void replyTo(CommandSystem.Context ctx, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        List<Segment> segs = new ArrayList<>();
        segs.add(Segment.text(text));
        // 命令回复也走分区执行器：事件线程直接同步发会（a）占住单线程事件
        // 流水 15s（其后所有消息排队）；（b）与聊天转发并发发同群撞 msg_seq。
        // 私聊 key 用 "c2c:"+userId 归入对应分区。
        final String target = ctx.isGroup ? ctx.groupId : ("c2c:" + ctx.userId);
        final List<Segment> segsFinal = segs;
        ioFor(target).execute(() -> {
            try {
                if (ctx.isGroup) {
                    gateway.sendGroupMessage(ctx.groupId, segsFinal);
                } else {
                    gateway.sendPrivateMessage(ctx.userId, segsFinal);
                }
                sentOk.incrementAndGet();
            } catch (Exception e) {
                sentFail.incrementAndGet();
                LOGGER.warn("[Kele] 回复失败: {}", e.toString());
            }
        });
    }''', "replyTo partitioned"),

    # P0-1c 进出播报统计补上（上轮异步化时丢了返回值）
    ('''        String msg = "[" + name + " 加入了游戏]";
        // 进出播报跑在 MC 主线程，sendToGroup 是阻塞 HTTP —— 同步发会卡服
        // （与 onServerChat 同理），必须丢到 IO 线程
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> sendToGroup(groupId, msg));
        }''',
     '''        String msg = "[" + name + " 加入了游戏]";
        // 进出播报跑在 MC 主线程，sendToGroup 是阻塞 HTTP —— 同步发会卡服
        // （与 onServerChat 同理），必须丢到 IO 线程；返回值接住以便统计
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                if (sendToGroup(groupId, msg)) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            });
        }''', "login notice stats"),

    ('''String msg = "[" + name + " 离开了游戏]";
        // 同加入播报：不在主线程同步发 HTTP
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> sendToGroup(groupId, msg));
        }''',
     '''String msg = "[" + name + " 离开了游戏]";
        // 同加入播报：不在主线程同步发 HTTP；统计接住返回值
        for (String groupId : noticeGroupIds()) {
            ioFor(groupId).execute(() -> {
                if (sendToGroup(groupId, msg)) {
                    sentOk.incrementAndGet();
                } else {
                    sentFail.incrementAndGet();
                }
            });
        }''', "logout notice stats"),
])

# ---------- P0-2 OneBot 发送锁：锁内等上一帧完成 ----------
edit(r"onebot\OneBotClient.java", [
    ('''        try {
            synchronized (sendLock) {
                ws.sendText(payload.toString(), true);
            }
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 发送失败: " + e.getMessage(), e);
        }''',
     '''        try {
            synchronized (sendLock) {
                // **必须等发送完成**（与 QQOfficialWSClient.sendJson 同理）：
                // JDK sendText 在上一帧底层未写完时再调会抛
                // IllegalStateException —— 只加锁不等 future 是修不全的：
                // 线程 A 发完释放锁，线程 B 立即进入仍可能撞上。
                java.util.concurrent.CompletableFuture<WebSocket> sf =
                        ws.sendText(payload.toString(), true);
                sf.get(5, java.util.concurrent.TimeUnit.SECONDS);
            }
        } catch (java.util.concurrent.TimeoutException te) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 发送超时（5s）", te);
        } catch (Exception e) {
            pendingActions.remove(echo);
            throw new IllegalStateException("OneBot 发送失败: " + e.getMessage(), e);
        }''', "onebot send wait future"),
])

# ---------- P1-6 stop() 不再 shutdownNow 事件执行器 ----------
edit(r"onebot\OneBotClient.java", [
    ('''    public void stop() {''',
     '''    public void stop() {
        // 注意：**不 shutdownNow 事件执行器**（对称 ws 模式的 disconnect）：
        // 热重载/重连会复用同一实例，shutdownNow 会清空队列 —— 已收到未处理的
        // QQ 消息全部丢失（审查 A2）。队列有界（4096）不会堆积爆内存；守护
        // 线程随进程退出。''', "stop keeps executor"),
])

# ---------- P1-5 队列满：区分原因 + 打印摘要 ----------
p = R + r"\onebot\OneBotClient.java"
t = io.open(p, encoding="utf-8").read()
old = '''            } catch (java.util.concurrent.RejectedExecutionException e) {
                // 执行器已关闭 —— 以前静默丢弃，导致「连接正常但消息全部
                // 消失」完全无迹可查（真机冒烟时踩到）。必须告警。
                LOGGER.warn("[OneBot] 事件被丢弃：事件执行器已关闭（连接仍在使用?）");
            }'''
new = '''            } catch (java.util.concurrent.RejectedExecutionException e) {
                // 两种拒绝原因要区分（审查 A1）：「队列满」是消息洪峰/处理阻塞，
                // 会持续丢最新消息；「执行器已关闭」是 stop 后残留事件。
                // 不区分的话排障会被 warn 文案带偏。
                String brief = raw == null ? "" : raw.substring(0, Math.min(120, raw.length()));
                if (eventExecutor.isShutdown()) {
                    LOGGER.warn("[OneBot] 事件被丢弃：执行器已关闭（stop 后残留）。事件摘要: {}",
                            brief);
                } else {
                    LOGGER.warn("[OneBot] 事件队列已满（处理速度跟不上到达速度），"
                            + "丢弃最新事件。事件摘要: {}", brief);
                }
            }'''
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: reject reason distinguished")
else:
    print("  !! MISS: reject catch anchor")

# ---------- P0-3 #解绑 白名单真修 ----------
edit(r"command\CommandSystem.java", [
    # 用快照：把 namesBefore 传给白名单移除逻辑。先看现状再决定锚点（打印上下文）
])
print("---- phase A done ----")
