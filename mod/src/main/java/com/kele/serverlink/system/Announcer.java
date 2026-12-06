package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.ServerQuery;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 定时广播 + 卡顿告警。
 *
 * <p>两项都由同一个秒级调度推进，避免开多余的线程：
 * <ul>
 *   <li><b>定时广播</b>：{@code system.announce.items} 里每项
 *       {@code {interval: 秒, message: "..."}}，按固定间隔播报到指定群；</li>
 *   <li><b>卡顿告警</b>：TPS 连续低于阈值达到判定时长后，推一条告警到
 *       管理群，并进入冷却（默认 5 分钟），避免刷屏。</li>
 * </ul>
 *
 * <p>播报目标：配置里 {@code groups} 为空时走
 * {@code notice_forward_groups → forward_group_ids → group_ids} 回退链，
 * 与其它播报一致。
 */
public final class Announcer {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Announce");

    private final YamlConfig config;
    private final Supplier<MinecraftServer> serverSupplier;
    /** 播报发送回调：(groupId, text)。 */
    private final BiConsumer<String, String> sender;

    // ---- 定时广播状态 ----
    private static final class Item {
        final String message;
        final long intervalSeconds;
        long nextDueAt;

        /** 只在这些星期发（1=周一 … 7=周日）；空 = 每天。 */
        java.util.Set<Integer> weekdays = new java.util.HashSet<>();
        /** 每天只在这个时间段内发（含 from，不含 to）；null = 全天。 */
        java.time.LocalTime timeFrom;
        java.time.LocalTime timeTo;
        /** 一次性播报的时刻；非 null 时忽略 interval，到点发一次。 */
        java.time.LocalDateTime at;
        /** 一次性是否已发过。 */
        boolean sent;

        Item(String message, long intervalSeconds, long nextDueAt) {
            this.message = message;
            this.intervalSeconds = intervalSeconds;
            this.nextDueAt = nextDueAt;
        }
    }

    /** 解析星期列表：支持 sat/sun、周六/周日、6/7。 */
    static java.util.Set<Integer> parseWeekdays(Object raw) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        if (raw == null) {
            return out;
        }
        java.util.List<?> list;
        if (raw instanceof List) {
            list = (List<?>) raw;
        } else {
            list = java.util.Arrays.asList(String.valueOf(raw).split("[,;\\s]+"));
        }
        for (Object o : list) {
            String s = String.valueOf(o).trim().toLowerCase();
            if (!s.isEmpty()) {
                int d = weekdayOf(s);
                if (d > 0) {
                    out.add(d);
                }
            }
        }
        return out;
    }

    /** 单个星期标识 → 1..7；认不出返回 -1。 */
    static int weekdayOf(String s) {
        switch (s) {
            case "mon": case "monday": case "周一": case "星期一": case "1":
                return 1;
            case "tue": case "tuesday": case "周二": case "星期二": case "2":
                return 2;
            case "wed": case "wednesday": case "周三": case "星期三": case "3":
                return 3;
            case "thu": case "thursday": case "周四": case "星期四": case "4":
                return 4;
            case "fri": case "friday": case "周五": case "星期五": case "5":
                return 5;
            case "sat": case "saturday": case "周六": case "星期六": case "6":
                return 6;
            case "sun": case "sunday": case "周日": case "星期日": case "星期天": case "7":
                return 7;
            default:
                return -1;
        }
    }

    /** 解析 "20:00" 这类时间；失败返回 null。 */
    static java.time.LocalTime parseTime(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim();
        try {
            if (s.contains(":")) {
                String[] p = s.split(":");
                return java.time.LocalTime.of(
                        Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()));
            }
            return java.time.LocalTime.of(Integer.parseInt(s), 0);
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析 "2027-01-01 00:00"；失败返回 null。 */
    static java.time.LocalDateTime parseDateTime(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim().replace('T', ' ');
        try {
            if (s.length() <= 10) {
                return java.time.LocalDate.parse(s).atStartOfDay();
            }
            return java.time.LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (Exception e) {
            return null;
        }
    }

    /** 当前时间是否满足该条目的星期/时间段约束。 */
    static boolean matchesSchedule(Item it, java.time.ZonedDateTime now) {
        if (!it.weekdays.isEmpty()
                && !it.weekdays.contains(now.getDayOfWeek().getValue())) {
            return false;
        }
        if (it.timeFrom == null || it.timeTo == null) {
            return true;
        }
        java.time.LocalTime t = now.toLocalTime();
        if (it.timeFrom.isBefore(it.timeTo)) {
            return !t.isBefore(it.timeFrom) && t.isBefore(it.timeTo);
        }
        // 跨午夜，如 22:00–02:00
        return !t.isBefore(it.timeFrom) || t.isBefore(it.timeTo);
    }

    private final List<Item> items = new ArrayList<>();

    // ---- 卡顿告警状态 ----
    /** 连续低于阈值的累计秒数。 */
    private double lagAccumulated;
    /** 上次告警时间（毫秒），用于冷却。 */
    private long lastAlertAt;
    /** 最近一次告警时的 TPS（进入告警后不重复推）。 */
    private boolean alerting;
    /** 本次卡顿开始时间（毫秒）；0 表示当前没在卡。 */
    private long lagStartedAt;
    /** 本次卡顿期间的最低 TPS。 */
    private double lagMinTps = 20.0;

    public Announcer(YamlConfig config, Supplier<MinecraftServer> serverSupplier,
                     BiConsumer<String, String> sender) {
        this.config = config;
        this.serverSupplier = serverSupplier;
        this.sender = sender;
        reload();
    }

    /** 重读配置（热重载）。 */
    public void reload() {
        synchronized (items) {
            items.clear();
            Object raw = config.getRaw("system.announce.items", null);
            if (raw instanceof List) {
                long now = System.currentTimeMillis();
                for (Object o : (List<?>) raw) {
                    if (!(o instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> m = (Map<?, ?>) o;
                    Object msg = m.get("message");
                    Object iv = m.get("interval");
                    if (msg == null || String.valueOf(msg).isEmpty()) {
                        continue;
                    }
                    long interval = 600;
                    try {
                        interval = (long) Double.parseDouble(String.valueOf(iv));
                    } catch (Exception ignored) {
                        // 配置写坏用默认 10 分钟，不阻断
                    }
                    if (interval < 10) {
                        interval = 10;
                    }
                    // 首次在 interval 之后播（不要在开服瞬间刷一条）
                    // 条件字段（都可选）：weekdays / time_from+time_to / at（一次性）
                    Item item = new Item(String.valueOf(msg), interval,
                            now + interval * 1000L);
                    item.weekdays = parseWeekdays(m.get("weekdays"));
                    item.timeFrom = parseTime(m.get("time_from"));
                    item.timeTo = parseTime(m.get("time_to"));
                    item.at = parseDateTime(m.get("at"));
                    // 一性性的首次计时用不到，置 0 表示「还没发」
                    if (item.at != null) {
                        item.nextDueAt = 0L;
                    }
                    items.add(item);
                }
            }
        }
        if (config.getBoolean("system.announce.enable", false)) {
            LOGGER.info("[广播] 已加载 {} 条定时广播", items.size());
        }
    }

    /**
     * 每秒推进一次。
     *
     * <p>由主类的调度任务调用（服务器主线程之外的独立线程）——
     * TPS 只读内存、发送走网关，都不需要主线程。
     */
    public void tick() {
        tickAnnounce();
        tickLagAlert();
    }

    /** 把条目的触发条件说成人话（给 #广播 列表 用）。 */
    static String condDesc(Item it) {
        if (it.at != null) {
            return "一次性 " + it.at.toString().replace('T', ' ')
                    + (it.sent ? "（已发）" : "（待发）");
        }
        StringBuilder sb = new StringBuilder();
        if (it.weekdays.isEmpty()) {
            sb.append("每 ").append(it.intervalSeconds).append(" 秒");
        } else {
            java.util.List<String> names = new java.util.ArrayList<>();
            String[] wd = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
            for (int d = 1; d <= 7; d++) {
                if (it.weekdays.contains(d)) {
                    names.add(wd[d]);
                }
            }
            sb.append(String.join("/", names)).append(" 每 ")
                    .append(it.intervalSeconds).append(" 秒");
        }
        if (it.timeFrom != null && it.timeTo != null) {
            sb.append("，仅在 ").append(it.timeFrom).append("-").append(it.timeTo);
        }
        return sb.toString();
    }

    /** 列出当前配置的定时消息（给 {@code #广播 列表} 用）。 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        boolean enabled = config.getBoolean("system.announce.enable", false);
        sb.append("定时广播：").append(enabled ? "已开启" : "已关闭").append('\n');
        java.util.List<String> groups = targetGroups("system.announce.groups");
        sb.append("目标群：").append(groups.isEmpty() ? "（未指定，回退通知/转发群）"
                : String.join(", ", groups)).append('\n');
        java.util.List<Item> snapshot;
        synchronized (items) {
            snapshot = new ArrayList<>(items);
        }
        if (snapshot.isEmpty()) {
            sb.append("\n还没有配置任何定时消息。\n")
                    .append("在 config.yml 的 system.announce.items 里加，例如：\n")
                    .append("  system:\n")
                    .append("    announce:\n")
                    .append("      enable: true\n")
                    .append("      items:\n")
                    .append("        - interval: 1800\n")
                    .append("          message: \"服务器在线 {online}/{max} 人，欢迎加入！\"");
            return sb.toString();
        }
        sb.append("共 ").append(snapshot.size()).append(" 条：\n");
        long now = System.currentTimeMillis();
        for (int i = 0; i < snapshot.size(); i++) {
            Item it = snapshot.get(i);
            long remain = Math.max(0, it.nextDueAt - now) / 1000L;
            String text = it.message.length() > 60
                    ? it.message.substring(0, 60) + "…" : it.message;
            sb.append(i + 1).append(". ").append(condDesc(it))
                    .append("（约 ").append(remain).append(" 秒后） ")
                    .append(text).append('\n');
        }
        return sb.toString().trim();
    }

    /**
     * 立即发送第 {@code index} 条定时消息（下标从 1 开始）。
     */
    public String triggerNow(int index) {
        java.util.List<Item> snapshot;
        synchronized (items) {
            snapshot = new ArrayList<>(items);
        }
        if (snapshot.isEmpty()) {
            return "还没有配置任何定时消息（见 system.announce.items）。";
        }
        int idx = index - 1;
        if (idx < 0 || idx >= snapshot.size()) {
            return "序号超范围：共 " + snapshot.size() + " 条。";
        }
        Item it = snapshot.get(idx);
        int online = 0;
        int max = 0;
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            online = ServerQuery.onlineCount(server);
            max = ServerQuery.maxPlayers(server);
        }
        String text = it.message
                .replace("{online}", String.valueOf(online))
                .replace("{max}", String.valueOf(max));
        int sent = 0;
        for (String groupId : targetGroups("system.announce.groups")) {
            try {
                sender.accept(groupId, text);
                sent++;
            } catch (Exception e) {
                LOGGER.warn("[广播] 立即发送到群 {} 失败: {}", groupId, e.toString());
            }
        }
        // 重置这条的计时，避免刚手动发完又立刻自动发一次
        synchronized (items) {
            it.nextDueAt = System.currentTimeMillis() + it.intervalSeconds * 1000L;
        }
        return "已发送第 " + index + " 条到 " + sent + " 个群：" + text;
    }

    // ------------------------------------------------------------------ //
    // 定时广播
    // ------------------------------------------------------------------ //

    private void tickAnnounce() {
        if (!config.getBoolean("system.announce.enable", false)) {
            return;
        }
        int online = 0;
        int max = 0;
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            online = ServerQuery.onlineCount(server);
            max = ServerQuery.maxPlayers(server);
        }
        long now = System.currentTimeMillis();
        List<Item> due;
        synchronized (items) {
            due = new ArrayList<>();
            java.time.ZonedDateTime nowZ = java.time.ZonedDateTime.now();
            for (Item it : items) {
                // 一次性：到点发一次，发过就永久跳过
                if (it.at != null) {
                    if (!it.sent && !nowZ.toLocalDateTime().isBefore(it.at)) {
                        due.add(it);
                        it.sent = true;
                    }
                    continue;
                }
                // 星期 / 时间段不满足 → 本次跳过（不重置计时，条件恢复后按原节奏发）
                if (!matchesSchedule(it, nowZ)) {
                    continue;
                }
                if (now >= it.nextDueAt) {
                    due.add(it);
                    it.nextDueAt = now + it.intervalSeconds * 1000L;
                }
            }
        }
        for (Item it : due) {
            String text = it.message
                    .replace("{online}", String.valueOf(online))
                    .replace("{max}", String.valueOf(max));
            for (String groupId : targetGroups("system.announce.groups")) {
                try {
                    sender.accept(groupId, text);
                } catch (Exception e) {
                    LOGGER.warn("[广播] 发送到群 {} 失败: {}", groupId, e.toString());
                }
            }
        }
    }

    // ------------------------------------------------------------------ //
    // 卡顿告警
    // ------------------------------------------------------------------ //

    private void tickLagAlert() {
        if (!config.getBoolean("system.lag_alert.enable", false)) {
            return;
        }
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            return;
        }
        double threshold = config.getDouble("system.lag_alert.tps_threshold", 15.0);
        // 阈值钳制：>=20 永远不会触发，<=0 则永远触发 —— 都给安全边界
        if (threshold <= 0) {
            threshold = 1.0;
        }
        if (threshold > 20) {
            threshold = 20;
        }
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 10);
        if (needSeconds < 1) {
            needSeconds = 1;
        }
        long cooldownMs = config.getInt("system.lag_alert.cooldown_seconds", 300) * 1000L;

        ServerQuery.TickStats stats = ServerQuery.tickStats(server);
        if (stats.samples == 0) {
            return;
        }
        boolean lagging = stats.isLagging() && stats.tps < threshold;

        if (!lagging) {
            // 恢复正常：清累计，允许下次再报
            if (alerting) {
                long lastedSec = lagStartedAt > 0
                        ? (System.currentTimeMillis() - lagStartedAt) / 1000 : 0;
                double minTps = lagMinTps;
                LOGGER.info("[告警] TPS 已恢复（{}），持续约 {}s，最低 {}",
                        String.format("%.2f", stats.tps), lastedSec,
                        String.format("%.2f", minTps));
                // **恢复后补发**：卡得最狠的时候，本模组的告警线程可能也跑不动
                // （GC/CPU 打满），那一刻发不出 QQ 消息是物理限制。恢复后补一条
                // 总结，至少让用户知道「刚才卡了多久、最低到多少」。
                if (lastedSec >= 5
                        && config.getBoolean("system.lag_alert.recover_notice", true)) {
                    String txt = String.format(
                            "服务器卡顿已恢复\n持续约 %d 秒\n最低 TPS：%.2f\n当前 TPS：%.2f",
                            lastedSec, minTps, stats.tps);
                    for (String groupId : targetGroups("system.lag_alert.groups")) {
                        try {
                            sender.accept(groupId, txt);
                        } catch (Exception e) {
                            LOGGER.warn("[告警] 恢复通知发送到群 {} 失败: {}",
                                    groupId, e.toString());
                        }
                    }
                }
            }
            lagAccumulated = 0;
            alerting = false;
            lagStartedAt = 0;
            lagMinTps = 20.0;
            return;
        }

        if (lagStartedAt == 0) {
            lagStartedAt = System.currentTimeMillis();
        }
        if (stats.tps < lagMinTps) {
            lagMinTps = stats.tps;
        }
        lagAccumulated += 1.0;
        if (lagAccumulated < needSeconds) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAlertAt < cooldownMs) {
            return;
        }
        lastAlertAt = now;
        alerting = true;
        String text = String.format(
                "【卡顿告警】TPS 低于阈值\n当前 TPS：%.2f（阈值 %.1f）\n平均每 tick：%.2f ms\n样本：%d",
                stats.tps, threshold, stats.averageMs, stats.samples);
        LOGGER.warn("[告警] TPS {} 低于阈值 {}，推送告警", String.format("%.2f", stats.tps), threshold);
        for (String groupId : targetGroups("system.lag_alert.groups")) {
            try {
                sender.accept(groupId, text);
            } catch (Exception e) {
                LOGGER.warn("[告警] 发送到群 {} 失败: {}", groupId, e.toString());
            }
        }
    }

    /** 播报目标群：配置优先，否则沿 notice 回退链。 */
    private List<String> targetGroups(String path) {
        List<String> ids = config.getIdList(path);
        if (!ids.isEmpty()) {
            return ids;
        }
        ids = config.getIdList("connector.QQ.permissions.notice_forward_groups");
        if (!ids.isEmpty()) {
            return ids;
        }
        ids = config.getIdList("connector.QQ.permissions.forward_group_ids");
        if (!ids.isEmpty()) {
            return ids;
        }
        return config.getIdList("connector.QQ.permissions.group_ids");
    }

    /** 当前已加载的广播条数（状态展示用）。 */
    public int announceCount() {
        synchronized (items) {
            return items.size();
        }
    }
}
