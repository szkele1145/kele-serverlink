# -*- coding: utf-8 -*-
"""1) 虚拟号改为哈希分配（像真实 QQ 号）2) MC→QQ 回退最近活跃群。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = BASE + "\\" + path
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


# ---------- 1) IdMapper：哈希分配 ----------
edit(r"ws\IdMapper.java", [
    ('''            String virtual = String.valueOf(nextGroup++);
            groupVirtual.put(openid, virtual);
            groupRev.put(virtual, openid);
            save();
            LOGGER.info("[ID映射] 群 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''',
     '''            String virtual = hashVirtual(openid, BASE_GROUP, GROUP_RANGE, groupRev);
            groupVirtual.put(openid, virtual);
            groupRev.put(virtual, openid);
            save();
            LOGGER.info("[ID映射] 群 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''', "group hash"),

    ('''            String virtual = String.valueOf(nextUser++);
            userVirtual.put(openid, virtual);
            save();
            LOGGER.info("[ID映射] 用户 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''',
     '''            String virtual = hashVirtual(openid, BASE_USER, USER_RANGE, null);
            userVirtual.put(openid, virtual);
            save();
            LOGGER.info("[ID映射] 用户 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;''', "user hash"),

    ('''    /** 槽位号 → openid（未绑定返回 {@code null}）。 */''',
     '''    /** 每个号段可用数量（1 亿）。 */
    private static final long USER_RANGE = 100_000_000L;
    private static final long GROUP_RANGE = 100_000_000L;

    /**
     * 由 openid 确定性生成虚拟号（9 位，随机分布）。
     *
     * <p>为什么不用自增：自增让第一个号就是号段起点（300000000 /
     * 400000000），一眼就假 —— 用户明确反馈「完全不是 gensokyo 的效果」，
     * 且这种规整数字会让人怀疑绑定/权限的可信度。gensokyo 的虚拟号是
     * 分散的（如 819108640、981292169），这里用哈希达到同样观感。
     *
     * <p>确定性哈希的额外好处：即使映射表丢失，同一个 openid 也会重新
     * 得到同一个号（只要号段不变）。
     *
     * @param reverse 冲突检测用的反查表（虚拟号 → openid）；null 表示跳过
     */
    private String hashVirtual(String openid, long base, long range,
                               java.util.Map<String, String> reverse) {
        long h = openid.hashCode() & 0x7fffffffL;
        // 乘个素数打散：String.hashCode 对相似前缀（openid 常同前缀）太集中
        h = (h * 2_654_435_761L) & 0x7fffffffL;
        long id = base + (h % range);
        String candidate = String.valueOf(id);
        if (reverse != null) {
            int guard = 0;
            while (reverse.containsKey(candidate) && guard < 10_000) {
                id++;
                candidate = String.valueOf(id);
                guard++;
            }
        }
        return candidate;
    }

    /** 槽位号 → openid（未绑定返回 {@code null}）。 */''', "hash helper"),
])

# ---------- 2) 主类：最近活跃群 + forwardGroupIds 回退 ----------
edit(r"KeleServerLinkMod.java", [
    ('''    /** 投票系统（关键词驱动 + 命令查看；结算由调度任务每秒推进）。 */
    private VoteSystem voteSystem;''',
     '''    /**
     * 最近一次收到群消息的群号（配置形态）。
     *
     * <p>用途：{@code forward_group_ids} 与 {@code group_ids} 都空时，
     * 游戏内聊天默认发到「最近有消息的群」—— 否则用户不填群号就完全
     * 发不出去，而且日志里连一次发送尝试都没有（真机反馈）。
     */
    private volatile String lastActiveGroupId = "";

    /** 投票系统（关键词驱动 + 命令查看；结算由调度任务每秒推进）。 */
    private VoteSystem voteSystem;''', "last active group field"),

    ('''        // ---- 绑定提醒（bound_notice）----''',
     '''        // 记录最近活跃群（供 MC→QQ 在未配置转发群时回退）
        if (isGroup && groupId != null && !groupId.isEmpty()) {
            lastActiveGroupId = groupId;
        }

        // ---- 绑定提醒（bound_notice）----''', "record last active group"),

    ('''    /** 转发目标群列表。 */
    private List<String> forwardGroupIds() {
        List<String> ids = config.getIdList("connector.QQ.permissions.forward_group_ids");
        if (ids.isEmpty()) {
            ids = config.getIdList("connector.QQ.permissions.group_ids");
        }
        return ids;
    }''',
     '''    /**
     * 转发目标群列表。
     *
     * <p>回退链：{@code forward_group_ids} → {@code group_ids} →
     * **最近收到消息的群**。最后这一级很重要：用户常常只填了 appid/secret
     * 就开始用（群里能收到消息），但游戏内聊天完全发不出去 —— 因为前两级
     * 都是空，日志里连发送尝试都没有（真机反馈「mc-qq 无法发送」）。
     */
    private List<String> forwardGroupIds() {
        List<String> ids = config.getIdList("connector.QQ.permissions.forward_group_ids");
        if (ids.isEmpty()) {
            ids = config.getIdList("connector.QQ.permissions.group_ids");
        }
        if (ids.isEmpty()) {
            String last = lastActiveGroupId;
            if (!last.isEmpty()) {
                return List.of(last);
            }
        }
        return ids;
    }''', "forward group fallback"),
])
print("done")
