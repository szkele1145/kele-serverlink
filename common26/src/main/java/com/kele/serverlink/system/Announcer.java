package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.ServerQuery;
import com.kele.serverlink.util.Lang;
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
        /** true = 来自 config.yml；false = 群内命令添加（存 json）。 */
        boolean fromConfig = true;
        /** 每月几号（1-31）；0 = 不按月。 */
        int monthDay;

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
        // 每月几号（31 号在 2 月不存在 → 该月跳过，符合直觉）
        if (it.monthDay > 0 && now.getDayOfMonth() != it.monthDay) {
            return false;
        }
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

    /** 群内添加的条目持久化到这里（不写 config.yml，避免抹掉用户注释）。 */
    private java.nio.file.Path itemsFile;

    /** 设置持久化文件并加载（启动时调用一次）。 */
    public void setItemsFile(java.nio.file.Path file) {
        this.itemsFile = file;
        loadDynamic();
    }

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
            // 只清掉配置来源的条目，保留群内添加的（它们存 json）
            items.removeIf(it -> it.fromConfig);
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
                    // 一次性 / 时间窗口条目：首次计时置 0，由 tick 按条件判断。
                    // 否则 nextDueAt=now+interval 会落在窗口外，当天一次都不发。
                    if (item.at != null) {
                        item.nextDueAt = 0L;
                    } else if (item.timeFrom != null) {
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

    // ------------------------------------------------------------------ //
    // 运行时增删（群内命令）
    // ------------------------------------------------------------------ //

    /** 当前条目总数（配置 + 群内添加）。 */
    public int size() {
        synchronized (items) {
            return items.size();
        }
    }

    /**
     * 添加一条动态条目。
     *
     * @param message   播报内容
     * @param interval  间隔秒数（一次性/定时类条目也用它算下次时间，可传 0）
     * @param at        一次性时刻；null 表示非一次性
     * @param weekdays  星期集合（1-7）；空表示每天
     * @param timeFrom  每天生效起点；null 表示全天
     * @param timeTo    每天生效终点；null 表示全天
     * @return 添加后的序号（从 1 开始）
     */
    public int addDynamic(String message, long interval, java.time.LocalDateTime at,
                          java.util.Set<Integer> weekdays, int monthDay,
                          java.time.LocalTime timeFrom, java.time.LocalTime timeTo) {
        long intervalSec = Math.max(10, interval);
        Item it = new Item(message, intervalSec, System.currentTimeMillis() + intervalSec * 1000L);
        it.fromConfig = false;
        it.at = at;
        it.weekdays = weekdays == null ? new java.util.HashSet<>() : weekdays;
        it.monthDay = monthDay;
        it.timeFrom = timeFrom;
        it.timeTo = timeTo;
        if (at != null) {
            it.nextDueAt = 0L;
            // 一次性条目：如果时间已过，直接标记已发（避免补发）
            if (at.isBefore(java.time.LocalDateTime.now())) {
                it.sent = true;
            }
        } else if (timeFrom != null) {
            // 每天/每周这类「限定在某时刻」的条目：**首次计时置 0**，
            // 由 tick 按时间窗口判断。否则 nextDueAt = now + interval(24h)
            // 会导致「今天 20:00 添加、要等明天 20:00 才发第一次」。
            it.nextDueAt = 0L;
        }
        synchronized (items) {
            items.add(it);
            if (!saveDynamic()) {
                // 保存失败回滚，返回 -1 让调用方提示失败而不是报假成功。
                items.remove(it);
                return -1;
            }
            return items.size();
        }
    }

    /**
     * 删除指定序号的条目（只允许删群内添加的，配置项请改 config.yml）。
     *
     * @return 结果描述
     */
    public String removeAt(int index) {
        synchronized (items) {
            if (index < 1 || index > items.size()) {
                return Lang.t("k.4c50d53b99") + items.size() + Lang.t("k.955a56a16d");
            }
            Item it = items.get(index - 1);
            if (it.fromConfig) {
                return Lang.t("k.0527cd5e2f") + index + Lang.t("k.18b8aefdbb")
                        + Lang.t("k.1d9b97adf1");
            }
            Item removed = items.remove(index - 1);
            if (!saveDynamic()) {
                items.add(index - 1, removed);
                return "删除失败：保存广播条目时出错，请检查磁盘与日志。";
            }
            return Lang.t("k.c65245db98") + index + Lang.t("k.955a56a16d");
        }
    }

    /** 取某条的摘要（给删除/查看用）；越界返回 null。 */
    public String summaryAt(int index) {
        synchronized (items) {
            if (index < 1 || index > items.size()) {
                return null;
            }
            Item it = items.get(index - 1);
            return condDesc(it) + " " + it.message;
        }
    }

    /**
     * 把群内添加的条目写到 announce_items.json。
     *
     * <p>唯一临时文件 + fsync + 原子移动：旧实现直接 writeString 截断
     * 原文件，写到一半掉电/崩溃就把全部动态条目写坏。
     *
     * @return 是否保存成功
     */
    private boolean saveDynamic() {
        java.nio.file.Path f = itemsFile;
        if (f == null) {
            return true;
        }
        try {
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            synchronized (items) {
                for (Item it : items) {
                    if (it.fromConfig) {
                        continue;
                    }
                    com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                    o.addProperty("message", it.message);
                    o.addProperty("interval", it.intervalSeconds);
                    if (it.at != null) {
                        o.addProperty("at", it.at.toString());
                    }
                    if (!it.weekdays.isEmpty()) {
                        com.google.gson.JsonArray w = new com.google.gson.JsonArray();
                        it.weekdays.forEach(w::add);
                        o.add("weekdays", w);
                    }
                    if (it.timeFrom != null) {
                        o.addProperty("time_from", it.timeFrom.toString());
                    }
                    if (it.timeTo != null) {
                        o.addProperty("time_to", it.timeTo.toString());
                    }
                    if (it.monthDay > 0) {
                        o.addProperty("month_day", it.monthDay);
                    }
                    o.addProperty("sent", it.sent);
                    arr.add(o);
                }
            }
            String text = new com.google.gson.GsonBuilder().setPrettyPrinting()
                    .create().toJson(arr);
            java.nio.file.Path dest = f.toAbsolutePath();
            if (java.nio.file.Files.isSymbolicLink(dest)) {
                dest = dest.toRealPath();
            }
            java.nio.file.Path parent = dest.getParent();
            if (parent != null) {
                java.nio.file.Files.createDirectories(parent);
            }
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile(
                    parent, "announce-", ".tmp");
            try {
                try (java.nio.channels.FileChannel ch =
                             java.nio.channels.FileChannel.open(tmp,
                                     java.nio.file.StandardOpenOption.WRITE)) {
                    java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(
                            text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    while (buf.hasRemaining()) {
                        ch.write(buf);
                    }
                    ch.force(true);
                }
                try {
                    java.nio.file.Files.move(tmp, dest,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    java.nio.file.Files.move(tmp, dest,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                java.nio.file.Files.deleteIfExists(tmp);
            }
            return true;
        } catch (Exception e) {
            LOGGER.warn("[广播] 保存群内条目失败：{}", e.toString());
            return false;
        }
    }

    /** 从 announce_items.json 加载群内添加的条目。 */
    private void loadDynamic() {
        java.nio.file.Path f = itemsFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            String text = java.nio.file.Files.readString(f,
                    java.nio.charset.StandardCharsets.UTF_8);
            com.google.gson.JsonArray arr = com.google.gson.JsonParser
                    .parseString(text).getAsJsonArray();
            // 先建临时表：单条坏数据只跳过该条；整体解析失败保留内存现状。
            java.util.List<Item> loadedItems = new ArrayList<>();
            int skipped = 0;
            for (com.google.gson.JsonElement el : arr) {
                try {
                    if (!el.isJsonObject()) {
                        skipped++;
                        continue;
                    }
                    com.google.gson.JsonObject o = el.getAsJsonObject();
                    String msg = o.has("message") && o.get("message").isJsonPrimitive()
                            ? o.get("message").getAsString() : "";
                    if (msg.isEmpty()) {
                        skipped++;
                        continue;
                    }
                    long interval = 600;
                    if (o.has("interval") && o.get("interval").isJsonPrimitive()) {
                        try {
                            interval = o.get("interval").getAsLong();
                        } catch (Exception ignored) {
                            interval = 600;
                        }
                    }
                    interval = Math.max(10, interval);
                    Item it = new Item(msg, interval,
                            System.currentTimeMillis() + interval * 1000L);
                    it.fromConfig = false;
                    if (o.has("at") && o.get("at").isJsonPrimitive()) {
                        it.at = parseDateTime(o.get("at").getAsString());
                        it.nextDueAt = 0L;
                    }
                    if (o.has("weekdays") && o.get("weekdays").isJsonArray()) {
                        java.util.Set<Integer> wd = new java.util.HashSet<>();
                        for (com.google.gson.JsonElement w : o.getAsJsonArray("weekdays")) {
                            if (!w.isJsonPrimitive()) {
                                continue;
                            }
                            int d = weekdayOf(w.getAsString().trim().toLowerCase());
                            if (d > 0) {
                                wd.add(d);
                            }
                        }
                        it.weekdays = wd;
                    }
                    if (o.has("time_from") && o.get("time_from").isJsonPrimitive()) {
                        it.timeFrom = parseTime(o.get("time_from").getAsString());
                    }
                    if (o.has("time_to") && o.get("time_to").isJsonPrimitive()) {
                        it.timeTo = parseTime(o.get("time_to").getAsString());
                    }
                    if (o.has("month_day") && o.get("month_day").isJsonPrimitive()) {
                        try {
                            it.monthDay = o.get("month_day").getAsInt();
                        } catch (Exception ignored) {
                            it.monthDay = 0;
                        }
                    }
                    if (o.has("sent") && o.get("sent").isJsonPrimitive()) {
                        try {
                            it.sent = o.get("sent").getAsBoolean();
                        } catch (Exception ignored) {
                            it.sent = false;
                        }
                    }
                    loadedItems.add(it);
                } catch (Exception e) {
                    skipped++;
                }
            }
            synchronized (items) {
                items.removeIf(it -> !it.fromConfig);
                items.addAll(loadedItems);
            }
            if (!loadedItems.isEmpty() || skipped > 0) {
                LOGGER.info("[广播] 已加载 {} 条群内添加的定时消息{}",
                        loadedItems.size(),
                        skipped > 0 ? "（跳过 " + skipped + " 条坏数据）" : "");
            }
        } catch (Exception e) {
            LOGGER.warn("[广播] 加载群内条目失败，保留内存现状：{}", e.toString());
        }
    }

    /**
     * 用 {@code title} 指令在游戏内播报。
     *
     * <p>走主线程（{@code server.execute}）：命令必须由服务器线程执行。
     * 文本经 Gson 转义后拼成 JSON 组件，引号/反斜杠都安全。
     */
    void broadcastIngame(String text) {
        MinecraftServer s = serverSupplier.get();
        if (s == null || text == null || text.isEmpty()) {
            return;
        }
        try {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("text", text);
            final String cmd = "title @a title " + o;
            s.execute(() -> {
                try {
                    s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), cmd);
                } catch (Exception e) {
                    LOGGER.warn("[广播] 游戏内 title 执行失败：{}", e.toString());
                }
            });
        } catch (Exception e) {
            LOGGER.warn("[广播] 提交游戏内播报失败：{}", e.toString());
        }
    }

    /** 把条目的触发条件说成人话（给 #广播 列表 用）。 */
    /**
     * 卡顿告警的诊断信息（给 #状态 用）。
     *
     * <p>用户反馈「TPS 警告不生效」时，靠这一段就能区分：
     * 「告警没开」/「TPS 没真掉下去」/「目标群没配」。
     */
    public String lagStatus() {
        StringBuilder sb = new StringBuilder();
        boolean hasKey = config.contains("system.lag_alert.enable");
        boolean on = !hasKey || config.getBoolean("system.lag_alert.enable", true);
        double thr = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        double msThr = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
        sb.append(Lang.t("k.9bfe65a558")).append(on ? Lang.t("k.7ec124de94") : Lang.t("k.6c7d80eed6"))
                .append(Lang.t("k.1aad56f41a")).append(String.format("%.1f", thr)).append(" TPS")
                .append(Lang.t("k.401413c816")).append(String.format("%.0f", msThr)).append(Lang.t("k.b3cf93da79"))
                .append(config.getInt("system.lag_alert.sustain_seconds", 2)).append(Lang.t("k.5c81725b93"));
        if (!hasKey) {
            sb.append(Lang.t("k.cd552bf958"));
        }
        MinecraftServer server = serverSupplier.get();
        if (server != null) {
            ServerQuery.TickStats ts = ServerQuery.tickStats(server);
            sb.append(Lang.t("k.6c9890e455"))
                    .append(ts.samples > 0 ? String.format("%.2f", ts.tps) : Lang.t("k.81692a6cc2"))
                    .append(Lang.t("k.e975629245")).append(String.format("%.2f", ts.averageMs)).append(" ms/tick）");
        }
        java.util.List<String> groups = targetGroups("system.lag_alert.groups");
        sb.append(Lang.t("k.b4f6283b5b"))
                .append(groups.isEmpty() ? Lang.t("k.e3c377e326") : String.join(", ", groups));
        return sb.toString();
    }

    static String condDesc(Item it) {
        if (it.at != null) {
            return Lang.t("k.bf977d1db4") + it.at.toString().replace('T', ' ')
                    + (it.sent ? Lang.t("k.27c088b5e9") : Lang.t("k.e22c5b6b28"));
        }
        StringBuilder sb = new StringBuilder();
        if (it.monthDay > 0) {
            sb.append(Lang.t("k.48ed0bfc5a")).append(it.monthDay).append(Lang.t("k.7b12b4837c"));
            if (it.timeFrom != null && it.timeTo != null) {
                sb.append(' ').append(it.timeFrom);
            }
            return sb.toString();
        }
        if (it.weekdays.isEmpty()) {
            sb.append(Lang.t("k.2b34e9fbf7")).append(it.intervalSeconds).append(Lang.t("k.2136b197d3"));
        } else {
            java.util.List<String> names = new java.util.ArrayList<>();
            String[] wd = {"", Lang.t("k.2815769668"), Lang.t("k.805e852446"), Lang.t("k.1037f4b07d"), Lang.t("k.ccae71e45a"), Lang.t("k.6bde4e570b"), Lang.t("k.30892f00b3"), Lang.t("k.6fc56ccf32")};
            for (int d = 1; d <= 7; d++) {
                if (it.weekdays.contains(d)) {
                    names.add(wd[d]);
                }
            }
            sb.append(String.join("/", names)).append(Lang.t("k.cbcafaefea"))
                    .append(it.intervalSeconds).append(Lang.t("k.2136b197d3"));
        }
        if (it.timeFrom != null && it.timeTo != null) {
            sb.append(Lang.t("k.ec3ec89549")).append(it.timeFrom).append("-").append(it.timeTo);
        }
        return sb.toString();
    }

    /** 列出当前配置的定时消息（给 {@code #广播 列表} 用）。 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        boolean enabled = config.getBoolean("system.announce.enable", false);
        sb.append(Lang.t("k.c85ad9a08a")).append(enabled ? Lang.t("k.7ec124de94") : Lang.t("k.6c7d80eed6")).append('\n');
        java.util.List<String> groups = targetGroups("system.announce.groups");
        sb.append(Lang.t("k.122dbf7f12")).append(groups.isEmpty() ? Lang.t("k.f271358cce")
                : String.join(", ", groups)).append('\n');
        java.util.List<Item> snapshot;
        synchronized (items) {
            snapshot = new ArrayList<>(items);
        }
        if (snapshot.isEmpty()) {
            sb.append(Lang.t("k.303d3cfb9f"))
                    .append(Lang.t("k.4d205bbec7"))
                    .append("  system:\n")
                    .append("    announce:\n")
                    .append("      enable: true\n")
                    .append("      items:\n")
                    .append("        - interval: 1800\n")
                    .append(Lang.t("k.9e89d0eba2"));
            return sb.toString();
        }
        sb.append(Lang.t("k.ad81f5ea60")).append(snapshot.size()).append(Lang.t("k.fe5de2a002"));
        long now = System.currentTimeMillis();
        for (int i = 0; i < snapshot.size(); i++) {
            Item it = snapshot.get(i);
            long remain = Math.max(0, it.nextDueAt - now) / 1000L;
            String text = it.message.length() > 60
                    ? it.message.substring(0, 60) + "…" : it.message;
            sb.append(i + 1).append(". ").append(condDesc(it));
            // 倒计时只对「按间隔」类有意义：一次性条的 nextDueAt 恒为 0，
            // 定时类（每天/每周/每月）在等时间窗口，算出「约 0 秒后」都很怪
            if (it.at == null && it.timeFrom == null && remain > 0) {
                sb.append(Lang.t("k.4a4d159122")).append(remain).append(Lang.t("k.7d393e10f0"));
            }
            sb.append(' ').append(text).append('\n');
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
            return Lang.t("k.988e428949");
        }
        int idx = index - 1;
        if (idx < 0 || idx >= snapshot.size()) {
            return Lang.t("k.4c50d53b99") + snapshot.size() + Lang.t("k.955a56a16d");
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
        if (config.getBoolean("system.announce.ingame", true)) {
            broadcastIngame(text);
        }
        // 重置这条的计时，避免刚手动发完又立刻自动发一次
        synchronized (items) {
            it.nextDueAt = System.currentTimeMillis() + it.intervalSeconds * 1000L;
        }
        return Lang.t("k.5e836d10f7") + index + Lang.t("k.6eea88b87d") + sent + Lang.t("k.782fd1f631") + text;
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
            // 游戏内播报（title @a title ...）
            if (config.getBoolean("system.announce.ingame", true)) {
                broadcastIngame(text);
            }
            // 一次性条目发完就删（只删群内添加的；config.yml 里的留给用户自己改）
            if (it.at != null) {
                // 一次性播完就从列表移除（配置来源的也移除：本次运行不再显示，
                // 用户看到「已发」还挂在列表里会很困惑）。
                // 配置文件本身不动；重启会按 config.yml 重新加载 —— 如果不想
                // 再发，把那一项从 system.announce.items 里删掉即可。
                synchronized (items) {
                    items.remove(it);
                }
                if (!it.fromConfig) {
                    saveDynamic();
                    LOGGER.info("[广播] 一次性播报已发送并自动删除：{}", it.message);
                } else {
                    LOGGER.info("[广播] 一次性播报已发送并从列表移除（来自 config.yml，重启会重新加载）：{}",
                            it.message);
                }
            }
        }
    }

    // ------------------------------------------------------------------ //
    // 卡顿告警
    // ------------------------------------------------------------------ //

    private void tickLagAlert() {
        // **默认开启**（用户反馈「TPS 警告不生效」）：
        //   - 原来默认 false → 绝大多数用户根本没开过
        //   - 且判断用 getBoolean(path, false)：配置里显式写 enable: false
        //     和「根本没这个键」是**同一个结果**，无法区分
        // 现在改成：
        //   - 配置里**没有** enable 键 → 默认开启
        //   - 配置里写了 enable: true  → 开启
        //   - 配置里写了 enable: false → 尊重用户（他主动关的）
        // 纯内存生效，不写 config.yml（save() 会用 MiniYaml 重写整个文件、
        // 抹掉用户手写的注释）。
        if (!config.contains("system.lag_alert.enable")) {
            // 缺省 → 开启
        } else if (!config.getBoolean("system.lag_alert.enable", true)) {
            return;
        }
        MinecraftServer server = serverSupplier.get();
        if (server == null) {
            return;
        }
        // TPS 阈值：默认 17（20 是满速，17 已经明显掉档）
        double rawThreshold = config.getDouble("system.lag_alert.tps_threshold", 17.0);
        double threshold = rawThreshold;
        // 阈值钳制：>=20 永远不会触发（TPS 上限就是 20），<=0 则永远触发
        // —— 都给安全边界。显示时用 rawThreshold，让用户看到自己配的值。
        if (threshold <= 0) {
            threshold = 1.0;
        }
        if (threshold > 20) {
            threshold = 20;
        }
        // 单 tick 耗时阈值：默认 100ms（超过 50ms 的两倍，tick 必然在堆积）
        double msThreshold = config.getDouble("system.lag_alert.tick_ms_threshold", 100.0);
        if (msThreshold <= 0) {
            msThreshold = 100.0;
        }
        // 持续多久才算卡顿：默认 2 秒
        int needSeconds = config.getInt("system.lag_alert.sustain_seconds", 2);
        if (needSeconds < 1) {
            needSeconds = 1;
        }
        long cooldownMs = config.getInt("system.lag_alert.cooldown_seconds", 300) * 1000L;

        ServerQuery.TickStats stats = ServerQuery.tickStats(server);
        if (stats.samples == 0) {
            return;
        }
        // **两个条件任一满足即算卡顿**：
        //   1) TPS 低于阈值（默认 17）
        //   2) 平均每 tick 耗时超过阈值（默认 100ms）
        // 只看 TPS 的话，遇到「单 tick 巨慢但平均被稀释」的情况会漏判；
        // 只看耗时的话，短时抖动又会误报。两个一起看更稳。
        boolean lagging = stats.samples > 0
                && (stats.tps < threshold || stats.averageMs > msThreshold);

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
                            Lang.t("k.7446106174"),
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
                Lang.t("k.47b5365ef9"),
                stats.tps, rawThreshold, stats.averageMs, msThreshold, stats.samples);
        LOGGER.warn("[告警] TPS {}（阈值 {}）/ 平均 tick {}ms（阈值 {}ms），推送告警",
                String.format("%.2f", stats.tps), rawThreshold,
                String.format("%.2f", stats.averageMs), msThreshold);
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
