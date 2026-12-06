# -*- coding: utf-8 -*-
"""Announcer：支持运行时增删条目并持久化到 announce_items.json。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"

t = io.open(P, encoding="utf-8").read()
o = t

# ---------- 1) Item 加 dynamic 标记 ----------
t = t.replace('''        /** 一次性是否已发过。 */
        boolean sent;''',
'''        /** 一次性是否已发过。 */
        boolean sent;
        /** true = 来自 config.yml；false = 群内命令添加（存 json）。 */
        boolean fromConfig = true;''', 1)

# ---------- 2) 字段：动态条目的存储文件 ----------
t = t.replace('''    private final List<Item> items = new ArrayList<>();''',
'''    private final List<Item> items = new ArrayList<>();

    /** 群内添加的条目持久化到这里（不写 config.yml，避免抹掉用户注释）。 */
    private java.nio.file.Path itemsFile;

    /** 设置持久化文件并加载（启动时调用一次）。 */
    public void setItemsFile(java.nio.file.Path file) {
        this.itemsFile = file;
        loadDynamic();
    }''', 1)

# ---------- 3) reload：保留动态条目 ----------
t = t.replace('''    public void reload() {
        synchronized (items) {
            items.clear();''',
'''    public void reload() {
        synchronized (items) {
            // 只清掉配置来源的条目，保留群内添加的（它们存 json）
            items.removeIf(it -> it.fromConfig);''', 1)

# 配置条目创建时标 fromConfig = true（Item 默认就是 true，无需改）

if t == o:
    print("!! MISS: 基础字段替换失败")
else:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("ok: item flag + itemsFile + reload")

# ---------- 4) 追加管理方法（放在 describe 之前） ----------
t = io.open(P, encoding="utf-8").read()
anchor = "    /** 把条目的触发条件说成人话（给 #广播 列表 用）。 */"
methods = '''    // ------------------------------------------------------------------ //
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
                          java.util.Set<Integer> weekdays,
                          java.time.LocalTime timeFrom, java.time.LocalTime timeTo) {
        long intervalSec = Math.max(10, interval);
        Item it = new Item(message, intervalSec, System.currentTimeMillis() + intervalSec * 1000L);
        it.fromConfig = false;
        it.at = at;
        it.weekdays = weekdays == null ? new java.util.HashSet<>() : weekdays;
        it.timeFrom = timeFrom;
        it.timeTo = timeTo;
        if (at != null) {
            it.nextDueAt = 0L;
            // 一次性条目：如果时间已过，直接标记已发（避免补发）
            if (at.isBefore(java.time.LocalDateTime.now())) {
                it.sent = true;
            }
        }
        synchronized (items) {
            items.add(it);
            saveDynamic();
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
                return "序号超范围：共 " + items.size() + " 条。";
            }
            Item it = items.get(index - 1);
            if (it.fromConfig) {
                return "第 " + index + " 条来自 config.yml 的 system.announce.items，"
                        + "请改配置文件删除（重启或 #重载配置 生效）。";
            }
            items.remove(index - 1);
            saveDynamic();
            return "已删除第 " + index + " 条。";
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

    /** 把群内添加的条目写到 announce_items.json。 */
    private void saveDynamic() {
        java.nio.file.Path f = itemsFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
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
                o.addProperty("sent", it.sent);
                arr.add(o);
            }
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(arr),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[广播] 保存群内条目失败：{}", e.toString());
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
            int loaded = 0;
            synchronized (items) {
                for (com.google.gson.JsonElement el : arr) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    com.google.gson.JsonObject o = el.getAsJsonObject();
                    String msg = o.has("message") ? o.get("message").getAsString() : "";
                    if (msg.isEmpty()) {
                        continue;
                    }
                    long interval = o.has("interval") ? o.get("interval").getAsLong() : 600;
                    Item it = new Item(msg, Math.max(10, interval),
                            System.currentTimeMillis() + Math.max(10, interval) * 1000L);
                    it.fromConfig = false;
                    if (o.has("at")) {
                        it.at = parseDateTime(o.get("at").getAsString());
                        it.nextDueAt = 0L;
                    }
                    if (o.has("weekdays")) {
                        java.util.Set<Integer> wd = new java.util.HashSet<>();
                        for (com.google.gson.JsonElement w : o.getAsJsonArray("weekdays")) {
                            int d = weekdayOf(w.getAsString().trim().toLowerCase());
                            if (d > 0) {
                                wd.add(d);
                            }
                        }
                        it.weekdays = wd;
                    }
                    if (o.has("time_from")) {
                        it.timeFrom = parseTime(o.get("time_from").getAsString());
                    }
                    if (o.has("time_to")) {
                        it.timeTo = parseTime(o.get("time_to").getAsString());
                    }
                    if (o.has("sent") && o.get("sent").getAsBoolean()) {
                        it.sent = true;
                    }
                    items.add(it);
                    loaded++;
                }
            }
            if (loaded > 0) {
                LOGGER.info("[广播] 已加载 {} 条群内添加的定时消息", loaded);
            }
        } catch (Exception e) {
            LOGGER.warn("[广播] 加载群内条目失败：{}", e.toString());
        }
    }

''' + anchor
if anchor in t and "addDynamic" not in t:
    t = t.replace(anchor, methods, 1)
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("ok: dynamic add/remove/save/load")
else:
    print("!! MISS: methods anchor or exists")
