package com.kele.serverlink.ws;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ws 模式虚拟号映射（旧插件 id_map.py 的最小等价实现）。
 *
 * <p>官方平台只下发 openid（不透明字符串），没有真实 QQ 号/群号。
 * 本类给每个 openid 分配一个**稳定**的虚拟号：
 * <ul>
 *   <li>用户：{@code 100000000000} 起（12 位，100000xxx）</li>
 *   <li>群：{@code 200000000000} 起（12 位，200000xxx）</li>
 * </ul>
 *
 * <p>**号槽位自动绑定**（旧配置无感迁移的关键）：用户在配置
 * {@code group_ids} / {@code admin_group_ids} 里填的真实群号会先登记成
 * 「待绑定槽位」；首次收到某个群的 @消息时，把该群的 openid 按顺序绑定
 * 到下一个空槽位 —— 用户旧配置完全不用改。
 *
 * <p><b>持久化必须原子</b>（先 tmp 再 ATOMIC_MOVE）：映射关系是绑定
 * 语义的根基，写坏 = 虚拟号错位 = 消息发错人/权限错乱。
 *
 * <p><b>虚拟号永不复用</b>：解绑只解除槽位关联，不回收号码 —— 否则
 * 新群拿到旧群的号，历史消息/权限全部错乱（旧插件 #104 系列教训）。
 */
public final class IdMapper {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/IdMap");

    /**
     * 虚拟号起始值（9 位）。
     *
     * <p>为什么是 9 位：真实 QQ 号/群号是 5-11 位，早期用 12 位
     * （100000000000）一眼就假 —— 用户会把它当「不是 QQ 号」而不予采信，
     * 绑定、管理员配置、投票资格全都对不上。9 位既能与 10-11 位的真实号
     * 区分开（不会撞号），又落在「看起来像真实号」的区间内。
     *
     * <p>用户段与群段分开，避免同一个数字既是群又是人。
     */
    private static final long BASE_USER = 300_000_000L;
    private static final long BASE_GROUP = 400_000_000L;

    private final Path file;
    private final Object lock = new Object();

    /** openid → 虚拟群号（字符串）。 */
    private final Map<String, String> groupVirtual = new LinkedHashMap<>();
    /** 虚拟群号 → openid。 */
    private final Map<String, String> groupRev = new LinkedHashMap<>();
    /** openid → 虚拟用户号。 */
    private final Map<String, String> userVirtual = new LinkedHashMap<>();
    /** 虚拟用户号 → openid（toOpenid 反查用；无它则私聊回复全挂）。 */
    private final Map<String, String> userRev = new LinkedHashMap<>();
    /** 真实群号槽位 → openid（自动绑定结果）。 */
    private final Map<String, String> slotBinding = new LinkedHashMap<>();
    /** 下一个可用群号计数。 */
    private long nextGroup = BASE_GROUP;
    /** 下一个可用用户号计数。 */
    private long nextUser = BASE_USER;

    public IdMapper(Path file) {
        this.file = file;
    }

    // ------------------------------------------------------------------ //
    // 持久化
    // ------------------------------------------------------------------ //

    /** 从磁盘加载（文件损坏时不清空内存，见 JsonStore 同款容错）。 */
    public void load() {
        synchronized (lock) {
            if (file == null || !Files.exists(file)) {
                return;
            }
            try {
                JsonObject root = JsonParser.parseString(
                        Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                groupVirtual.clear();
                groupRev.clear();
                userVirtual.clear();
                slotBinding.clear();
                fill(root, "group_map", groupVirtual);
                fill(root, "user_map", userVirtual);
            // 由正向表重建反向表（与群映射同款）
            userRev.clear();
            for (java.util.Map.Entry<String, String> e : userVirtual.entrySet()) {
                userRev.put(e.getValue(), e.getKey());
            }
                for (Map.Entry<String, String> e : groupVirtual.entrySet()) {
                    groupRev.put(e.getValue(), e.getKey());
                }
                fill(root, "slot_binding", slotBinding);
                nextGroup = readCounter(root, "next_group", BASE_GROUP, groupVirtual, BASE_GROUP);
                nextUser = readCounter(root, "next_user", BASE_USER, userVirtual, BASE_USER);
                LOGGER.info("[ID映射] 已加载 {} 群 / {} 用户（{}）",
                        groupVirtual.size(), userVirtual.size(), file.getFileName());
            } catch (Exception e) {
                LOGGER.error("[ID映射] 加载失败: {}", e.toString());
            }
        }
    }

    private static void fill(JsonObject root, String key, Map<String, String> target) {
        if (!root.has(key) || !root.get(key).isJsonObject()) {
            return;
        }
        JsonObject obj = root.getAsJsonObject(key);
        for (String k : obj.keySet()) {
            target.put(k, obj.get(k).getAsString());
        }
    }

    /**
     * 计数器兜底：文件缺 next_user/next_group 字段（或被用户删了）时，
     * 按已有最大虚拟号 +1 重建 —— 否则会分配出**重复虚拟号**，消息发错人
     * （旧插件 10-18 修复的同款缺陷）。
     */
    private static long readCounter(JsonObject root, String key, long def,
                                    Map<String, String> used, long base) {
        if (root.has(key) && !root.get(key).isJsonNull()) {
            try {
                return Long.parseLong(root.get(key).getAsString());
            } catch (Exception ignored) {
                // 落到重建
            }
        }
        long max = base - 1;
        for (String v : used.values()) {
            try {
                max = Math.max(max, Long.parseLong(v));
            } catch (Exception ignored) {
                // 非虚拟号条目（如 openid 自映射），跳过
            }
        }
        return max + 1;
    }

    /** 原子写盘。 */
    public void save() {
        if (file == null) {
            return;
        }
        synchronized (lock) {
            try {
                Path parent = file.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                JsonObject root = new JsonObject();
                JsonObject gm = new JsonObject();
                for (Map.Entry<String, String> e : groupVirtual.entrySet()) {
                    gm.addProperty(e.getKey(), e.getValue());
                }
                root.add("group_map", gm);
                JsonObject um = new JsonObject();
                for (Map.Entry<String, String> e : userVirtual.entrySet()) {
                    um.addProperty(e.getKey(), e.getValue());
                }
                root.add("user_map", um);
                JsonObject sb = new JsonObject();
                for (Map.Entry<String, String> e : slotBinding.entrySet()) {
                    sb.addProperty(e.getKey(), e.getValue());
                }
                root.add("slot_binding", sb);
                root.addProperty("next_group", nextGroup);
                root.addProperty("next_user", nextUser);

                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, file,
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                LOGGER.error("[ID映射] 保存失败: {}", e.toString());
            }
        }
    }

    // ------------------------------------------------------------------ //
    // 分配与查询
    // ------------------------------------------------------------------ //

    /**
     * 取（或分配）群 openid 的虚拟号。
     *
     * @return 12 位虚拟群号（200000xxx）
     */
    public String toVirtualGroup(String openid) {
        if (openid == null || openid.isEmpty()) {
            return "";
        }
        synchronized (lock) {
            String existing = groupVirtual.get(openid);
            if (existing != null) {
                return existing;
            }
            String virtual = hashVirtual(openid, BASE_GROUP, GROUP_RANGE, groupRev.keySet());
            groupVirtual.put(openid, virtual);
            groupRev.put(virtual, openid);
            save();
            LOGGER.info("[ID映射] 群 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;
        }
    }

    /** 取（或分配）用户 openid 的虚拟号。 */
    public String toVirtualUser(String openid) {
        if (openid == null || openid.isEmpty()) {
            return "";
        }
        synchronized (lock) {
            String existing = userVirtual.get(openid);
            if (existing != null) {
                return existing;
            }
            // 用户也要冲突检测：两个 openid 撞同一虚拟号会让绑定关系互相污染
            String virtual = hashVirtual(openid, BASE_USER, USER_RANGE, userVirtual.values());
            userVirtual.put(openid, virtual);
            userRev.put(virtual, openid);
            save();
            LOGGER.info("[ID映射] 用户 {} → 虚拟号 {}", mask(openid), virtual);
            return virtual;
        }
    }

    /**
     * 虚拟号 → openid（查不到返回原文）。
     *
     * <p>同时查群映射与用户映射：WsGateway 的发送方向（群消息/私聊消息）
     * 都走这里 —— 私聊传的是虚拟用户号（100000xxx），只查群映射会漏，
     * 返回原文虚拟号会让官方 API 直接报错（ws 模式私聊回复全挂）。
     */
    public String toOpenid(String virtual) {
        synchronized (lock) {
            String openid = groupRev.get(virtual);
            if (openid != null) {
                return openid;
            }
            openid = userRev.get(virtual);
            return openid == null ? virtual : openid;
        }
    }

    /**
     * 自动绑定：把 openid 绑到配置里第一个未占用的号槽位。
     *
     * <p>槽位只应来自配置的 group_ids（真实群号）。**管理槽
     * （admin_group_ids）禁止自动绑**：任意群首条消息抢占管理槽的
     * 后果是全群变管理员，管理槽只能由管理员手动 #绑群。
     * 已绑过的群直接返回其槽位号。
     *
     * @return 绑定的真实群号；没有空槽位返回 {@code null}
     */
    public String autoBindSlot(String openid, List<String> slots) {
        return autoBindSlot(openid, slots, List.of());
    }

    /**
     * 自动绑定（带禁绑名单）：{@code forbiddenSlots}（管理槽）即使出现在
     * {@code slots} 里也绝不自动占用 —— 调用方传错列表时的纵深防御。
     */
    public String autoBindSlot(String openid, List<String> slots, List<String> forbiddenSlots) {
        if (openid == null || openid.isEmpty() || slots == null || slots.isEmpty()) {
            return null;
        }
        synchronized (lock) {
            // 已绑定过：返回已有槽位
            for (Map.Entry<String, String> e : slotBinding.entrySet()) {
                if (e.getValue().equals(openid)) {
                    return e.getKey();
                }
            }
            // 找第一个未被占用的槽位（只绑纯数字槽位 —— openid 原文直接填
            // 配置的场景不需要绑定）
            for (String slot : slots) {
                if (slot == null || slot.isEmpty() || !isNumeric(slot)
                        || (forbiddenSlots != null && forbiddenSlots.contains(slot))) {
                    continue;
                }
                if (!slotBinding.containsKey(slot)) {
                    slotBinding.put(slot, openid);
                    save();
                    LOGGER.info("[ID映射] 群 {} 已自动绑定到配置槽位 {}", mask(openid), slot);
                    return slot;
                }
            }
            return null;
        }
    }

    /** 每个号段可用数量（1 亿）。 */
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
     * @param taken 已占用的号集合（冲突时线性探测）；null 表示不检测
     */
    private String hashVirtual(String openid, long base, long range,
                               java.util.Collection<String> taken) {
        long h = openid.hashCode() & 0x7fffffffL;
        // 乘个素数打散：String.hashCode 对相似前缀（openid 常同前缀）太集中
        h = (h * 2_654_435_761L) & 0x7fffffffL;
        long id = base + (h % range);
        String candidate = String.valueOf(id);
        if (taken != null) {
            int guard = 0;
            while (taken.contains(candidate) && guard < 10_000) {
                id++;
                candidate = String.valueOf(id);
                guard++;
            }
        }
        return candidate;
    }

    /** 槽位号 → openid（未绑定返回 {@code null}）。 */
    public String openidOfSlot(String slot) {
        synchronized (lock) {
            return slotBinding.get(slot);
        }
    }

    /**
     * 手动绑定：把指定 openid 绑到**指定**槽位（旧插件 #绑群 等价实现）。
     *
     * <p>与自动绑定的差别：自动按「第一个空槽位」分配，用户无法控制
     * 哪个群绑哪个号 —— 迁移期多群场景下，绑错一个后面全错位，手动
     * 指定是刚需。
     *
     * <p>绑定规则：
     * <ul>
     *   <li>该 openid 已绑别的槽位 → 先解除旧绑定（换绑语义）；</li>
     *   <li>目标槽位已被别的群占用 → 返回失败（不能默默抢占 —— 用户
     *       大概率填错了号，静默覆盖会让两个群同时错乱）。</li>
     * </ul>
     *
     * @return 成功返回绑定后的槽位号；槽位被占用返回 {@code null}
     */
    public String bindSlotManually(String openid, String slot) {
        if (openid == null || openid.isEmpty() || slot == null || slot.isEmpty()) {
            return null;
        }
        synchronized (lock) {
            // 目标槽位已被其它群占用 → 拒绝（防呆）
            String occupant = slotBinding.get(slot);
            if (occupant != null && !occupant.equals(openid)) {
                LOGGER.warn("[ID映射] 手动绑定失败：槽位 {} 已被群 {} 占用",
                        slot, mask(occupant));
                return null;
            }
            // 该群已绑其它槽位 → 先解除
            String old = slotOfOpenid(openid);
            if (old != null && !old.equals(slot)) {
                slotBinding.remove(old);
            }
            slotBinding.put(slot, openid);
            save();
            LOGGER.info("[ID映射] 群 {} 已手动绑定到槽位 {}", mask(openid), slot);
            return slot;
        }
    }

    /**
     * 解除某群的手动/自动槽位绑定（旧插件 #解绑群 等价实现）。
     *
     * <p>只解除槽位关联，**不回收虚拟号**（虚拟号永不复用 —— 否则新群
     * 拿到旧群的号，历史消息/权限全部错乱）。
     *
     * @return 是否解除成功
     */
    public boolean unbindSlot(String openid) {
        if (openid == null || openid.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            String slot = slotOfOpenid(openid);
            if (slot == null) {
                return false;
            }
            slotBinding.remove(slot);
            save();
            LOGGER.info("[ID映射] 群 {} 的槽位 {} 绑定已解除", mask(openid), slot);
            return true;
        }
    }

    /** 该 openid 绑定的槽位号（未绑定返回 {@code null}）。 */
    public String slotOfOpenid(String openid) {
        synchronized (lock) {
            for (Map.Entry<String, String> e : slotBinding.entrySet()) {
                if (e.getValue().equals(openid)) {
                    return e.getKey();
                }
            }
            return null;
        }
    }

    /** 已绑定的槽位 → openid 快照。 */
    public Map<String, String> slotBindings() {
        synchronized (lock) {
            return new LinkedHashMap<>(slotBinding);
        }
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** 日志里掩码 openid（中间打码，避免日志泄露用户标识）。 */
    private static String mask(String openid) {
        if (openid == null || openid.length() <= 8) {
            return openid == null ? "" : openid;
        }
        return openid.substring(0, 4) + "****" + openid.substring(openid.length() - 4);
    }
}
