package com.kele.serverlink.ws;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 被动回复池（msg_id + msg_seq）—— 绕开官方主动消息限额。
 *
 * <p>QQ 官方机器人「主动消息」有严格限额（群聊默认每月 4 条/群），但
 * <b>被动回复</b>不受限：每条收到的消息带一个 msg_id，回复时携带
 * {@code msg_id + msg_seq}（同一 msg_id 可回复 5 次，msg_seq 0~4）即可无限回复。
 *
 * <p>做法：把收到消息的 msg_id 存入池子，之后所有「主动」推送（MC 聊天
 * 转发、玩家进出通知）都挂到<b>目标群池子里最新</b>的 msg_id 上，变成被动
 * 回复，从而绕开主动消息限额。
 *
 * <p>实现要点：
 * <ul>
 *   <li>按群（group_openid）维护 msg_id 池（有序、去重、FIFO 上限）；</li>
 *   <li>{@link #take} 弹出池中最新的 msg_id 及下一个可用 msg_seq；</li>
 *   <li>线程安全；仅在收到 GROUP_AT_MESSAGE / C2C 事件时入池。</li>
 * </ul>
 */
public final class QQReplyPool {

    /**
     * 每个群池子最多保留的 msg_id 数（防内存膨胀；活跃群 5 分钟窗口内
     * 64 条不够用 —— 每条可回 5 次，256 条 x 5 次 = 1280 次被动额度足够）。
     */
    private static final int POOL_LIMIT = 256;
    /** 单个 msg_id 官方最多允许回复 5 次（msg_seq 0-4）。 */
    private static final int MAX_SEQ = 5;
    /** msg_id 有效期（官方约 5 分钟，提前 30s 弃用）。 */
    private static final long MSG_TTL_MILLIS = (4 * 60 + 30) * 1000L;

    /** 单条 msg_id 的额度信息。 */
    private static final class Entry {
        /** msg_id 已用掉的被动回复次数。 */
        int seq;
        /** 备用通道：事件外层 id（也可能为空）。 */
        String eventId = "";
        /** event_id 已用掉的被动回复次数。 */
        int eventSeq;
        /** 入池时刻（毫秒）。 */
        long timestamp;

        Entry(long timestamp) {
            this.timestamp = timestamp;
        }

        boolean eventChannelExhausted() {
            return eventId == null || eventId.isEmpty() || eventSeq >= MAX_SEQ;
        }
    }

    /** 可重入锁：take() 内部会调用其他同类方法。 */
    private final Object lock = new Object();

    /** group_openid → (msg_id → 额度信息)，LinkedHashMap 保证插入序。 */
    private final Map<String, LinkedHashMap<String, Entry>> pools = new LinkedHashMap<>();

    /**
     * 收到消息时入池（可附带事件外层 id 作为备用被动回复通道）。
     */
    public void add(String groupOpenid, String msgId, String eventId) {
        if (groupOpenid == null || groupOpenid.isEmpty() || msgId == null || msgId.isEmpty()) {
            return;
        }
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.computeIfAbsent(groupOpenid, k -> new LinkedHashMap<>());
            Entry existing = pool.get(msgId);
            if (existing != null) {
                // 已存在：补充 event_id（可能事件先到、后来才有外层 id）
                if (eventId != null && !eventId.isEmpty() && existing.eventId.isEmpty()) {
                    existing.eventId = eventId;
                    existing.eventSeq = 0;
                }
                return;
            }
            while (pool.size() >= POOL_LIMIT) {
                Iterator<String> it = pool.keySet().iterator();
                it.next();
                it.remove();
            }
            Entry entry = new Entry(System.currentTimeMillis());
            if (eventId != null && !eventId.isEmpty()) {
                entry.eventId = eventId;
                entry.eventSeq = 0; // event_id 同样受 5 次被动回复限制
            }
            pool.put(msgId, entry);
        }
    }

    /**
     * 取池中最新的 msg_id 和下一个 msg_seq。
     *
     * <p>优先取最新的（最新的一定还在被动回复窗口内），其 msg_seq 用尽
     * 后回退到次新的，依此类推；池空或全部过期返回 {@code null}。
     *
     * @return {@code [msgId, seqString]} 或 {@code null}
     */
    public String[] take(String groupOpenid) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            if (pool == null || pool.isEmpty()) {
                return null;
            }

            // 反向（新→旧）遍历；用尽条目先记后删（避免迭代期变更）
            List<String> toDrop = new ArrayList<>();
            List<Map.Entry<String, Entry>> items = new ArrayList<>(pool.entrySet());
            for (int idx = 0; idx < items.size(); idx++) {
                Map.Entry<String, Entry> item = items.get(items.size() - 1 - idx);
                String msgId = item.getKey();
                Entry info = item.getValue();

                if (now - info.timestamp > MSG_TTL_MILLIS) {
                    // 新到旧遍历，第一条过期则更旧的必然全过期 →
                    // 当前及更旧的条目一并回收（不误删尚未遍历到的更新条目）。
                    for (int i = 0; i < items.size() - idx; i++) {
                        toDrop.add(items.get(i).getKey());
                    }
                    break;
                }
                if (info.seq >= MAX_SEQ) {
                    // msg_id 额度用尽：若 event_id 还有额度则保留条目
                    // （takeEvent 还要用），否则可回收
                    if (info.eventChannelExhausted()) {
                        toDrop.add(msgId);
                    }
                    continue; // 继续找次新的
                }
                // **msg_seq 必须从 1 开始**（官方取值 1-5）。Entry.seq 是
                // 「已用次数」，默认 0；之前直接把 0 当 seq 发出去，官方会
                // 拒绝第一条被动回复（自查发现的缺陷）。
                int seq = info.seq + 1;
                info.seq = seq;
                for (String m : toDrop) {
                    pool.remove(m);
                }
                return new String[]{msgId, String.valueOf(seq)};
            }

            // 未找到可用条目：仍清理本轮发现的用尽项
            for (String m : toDrop) {
                pool.remove(m);
            }
            return null;
        }
    }

    /**
     * 取最新的 event_id（外层事件 id 被动回复备用通道）。
     *
     * <p>msg_id 通道用尽/过期时使用。event_id 与 msg_id 一样每个事件最多
     * 被动回复 5 次，因此这里同样递增计数，超出即跳过（否则会反复拿到
     * 同一个已耗尽的 event_id，每次都被官方拒绝）。
     */
    public String takeEvent(String groupOpenid) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            if (pool == null || pool.isEmpty()) {
                return null;
            }
            List<String> toDrop = new ArrayList<>();
            List<Map.Entry<String, Entry>> items = new ArrayList<>(pool.entrySet());
            for (int idx = items.size() - 1; idx >= 0; idx--) {
                Map.Entry<String, Entry> item = items.get(idx);
                String msgId = item.getKey();
                Entry info = item.getValue();
                if (now - info.timestamp > MSG_TTL_MILLIS) {
                    break; // 新到旧遍历，第一条过期则更旧的必然过期
                }
                if (info.eventId.isEmpty()) {
                    continue;
                }
                if (info.eventSeq >= MAX_SEQ) {
                    toDrop.add(msgId);
                    continue;
                }
                info.eventSeq = info.eventSeq + 1;
                for (String m : toDrop) {
                    pool.remove(m);
                }
                return info.eventId;
            }
            for (String m : toDrop) {
                pool.remove(m);
            }
            return null;
        }
    }

    /** 某 msg_id 回复报错（如序列号错误）时丢弃。 */
    public void drop(String groupOpenid, String msgId) {
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            if (pool != null) {
                pool.remove(msgId);
                if (pool.isEmpty()) {
                    pools.remove(groupOpenid);
                }
            }
        }
    }

    /**
     * event_id 通道被官方拒绝时，摘掉所有引用该 event_id 的条目的
     * event_id 字段。
     *
     * <p>一个 event 可能对应池中多条 msg_id；只清 event_id 而不删条目，
     * 可保留这些条目尚未用尽的 msg_id 额度（两条通道相互独立）。
     */
    public void dropEvent(String groupOpenid, String eventId) {
        if (eventId == null || eventId.isEmpty()) {
            return;
        }
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            if (pool == null) {
                return;
            }
            for (Entry info : pool.values()) {
                if (eventId.equals(info.eventId)) {
                    info.eventId = "";
                    info.eventSeq = MAX_SEQ; // 标记该通道已废
                }
            }
        }
    }

    public void clear() {
        synchronized (lock) {
            pools.clear();
        }
    }

    /**
     * 主动清理全部过期/用尽的 msg_id（心跳线程定期调用）。
     *
     * @return 清理掉的条目数
     */
    public int cleanup() {
        long now = System.currentTimeMillis();
        int removed = 0;
        synchronized (lock) {
            for (String groupOpenid : new ArrayList<>(pools.keySet())) {
                LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
                if (pool == null) {
                    continue;
                }
                List<String> stale = new ArrayList<>();
                for (Map.Entry<String, Entry> item : pool.entrySet()) {
                    Entry info = item.getValue();
                    boolean expired = now - info.timestamp > MSG_TTL_MILLIS;
                    boolean exhausted = info.seq >= MAX_SEQ && info.eventChannelExhausted();
                    if (expired || exhausted) {
                        stale.add(item.getKey());
                    }
                }
                for (String mid : stale) {
                    pool.remove(mid);
                }
                removed += stale.size();
                // 空池子整个移除，防小对象累积
                if (pool.isEmpty()) {
                    pools.remove(groupOpenid);
                }
            }
        }
        return removed;
    }

    /** 池中条目数（诊断用）。 */
    public int size(String groupOpenid) {
        synchronized (lock) {
            LinkedHashMap<String, Entry> pool = pools.get(groupOpenid);
            return pool == null ? 0 : pool.size();
        }
    }

    /** 全部群的池条目总数（诊断用）。 */
    public int totalSize() {
        synchronized (lock) {
            int total = 0;
            for (LinkedHashMap<String, Entry> pool : pools.values()) {
                total += pool.size();
            }
            return total;
        }
    }

    /** 已入池的群数量（诊断用）。 */
    public int groupCount() {
        synchronized (lock) {
            return pools.size();
        }
    }
}
