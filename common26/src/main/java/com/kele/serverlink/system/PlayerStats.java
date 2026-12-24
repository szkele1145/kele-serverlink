package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 玩家统计（在线时长 / 发言数 / 死亡数）与排行榜。
 *
 * <p>数据存 {@code stats.json}，结构：
 * <pre>
 * {"players": {"Steve": {"online_seconds": 3600, "messages": 42, "deaths": 3}}}
 * </pre>
 *
 * <p>线程：登录/登出/聊天/死亡事件都在服务器主线程，写入天然串行；
 * {@code #排行} 读取也在事件线程，但为了保险仍用 {@link JsonStore}
 * 的锁保护 + 原子写盘。
 */
public final class PlayerStats extends JsonStore {

    /** 单玩家统计。 */
    public static final class Entry {
        public long onlineSeconds;
        public int messages;
        public int deaths;

        public Entry() {
        }

        public Entry(long onlineSeconds, int messages, int deaths) {
            this.onlineSeconds = onlineSeconds;
            this.messages = messages;
            this.deaths = deaths;
        }
    }

    /** 排行维度。 */
    public enum Field {
        ONLINE(Lang.t("k.10d7940662")),
        MESSAGES(Lang.t("k.53fb3ed84e")),
        DEATHS(Lang.t("k.2c8aba1f12"));

        private final String label;

        Field(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 每玩家记录上限：超出后淘汰在线时长最短的（防止 stats.json 无限增长）。 */
    private static final int MAX_PLAYERS = 2000;

    private final Map<String, Entry> players = new LinkedHashMap<>();

    public PlayerStats(Path file) {
        super(file);
    }

    @Override
    public void load() {
        super.load();
        synchronized (lock) {
            players.clear();
            Object raw = data.get("players");
            if (!(raw instanceof JsonElement) || !((JsonElement) raw).isJsonObject()) {
                return;
            }
            JsonObject obj = ((JsonElement) raw).getAsJsonObject();
            for (String name : obj.keySet()) {
                JsonElement v = obj.get(name);
                if (v == null || !v.isJsonObject()) {
                    continue;
                }
                JsonObject o = v.getAsJsonObject();
                Entry e = new Entry();
                e.onlineSeconds = longOf(o, "online_seconds");
                e.messages = (int) longOf(o, "messages");
                e.deaths = (int) longOf(o, "deaths");
                players.put(name, e);
            }
        }
    }

    private static long longOf(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return 0;
        }
        try {
            return o.get(key).getAsLong();
        } catch (Exception e) {
            // 用户手改坏了不该让统计系统起不来
            return 0;
        }
    }

    private Entry ensure(String playerName) {
        return players.computeIfAbsent(playerName, k -> new Entry());
    }

    /** 累加在线时长（秒）。 */
    public void addOnlineSeconds(String playerName, long seconds) {
        if (playerName == null || playerName.isEmpty() || seconds <= 0) {
            return;
        }
        synchronized (lock) {
            ensure(playerName).onlineSeconds += seconds;
            saveLocked();
        }
    }

    /** 发言 +1。 */
    public void incMessages(String playerName) {
        if (playerName == null || playerName.isEmpty()) {
            return;
        }
        synchronized (lock) {
            ensure(playerName).messages++;
            trimIfNeeded();
            saveLocked();
        }
    }

    /** 死亡 +1。 */
    public void incDeaths(String playerName) {
        if (playerName == null || playerName.isEmpty()) {
            return;
        }
        synchronized (lock) {
            ensure(playerName).deaths++;
            trimIfNeeded();
            saveLocked();
        }
    }

    /** 取某玩家统计（没有返回全 0 的临时对象）。 */
    public Entry get(String playerName) {
        synchronized (lock) {
            Entry e = players.get(playerName);
            return e == null ? new Entry() : new Entry(e.onlineSeconds, e.messages, e.deaths);
        }
    }

    /**
     * 排行榜 Top N。
     *
     * @param field 维度
     * @param n     条数
     * @return 从高到低
     */
    public List<Map.Entry<String, Entry>> top(Field field, int n) {
        synchronized (lock) {
            List<Map.Entry<String, Entry>> list = new ArrayList<>(players.entrySet());
            Comparator<Map.Entry<String, Entry>> cmp = switch (field) {
                case ONLINE -> (a, b) -> Long.compare(b.getValue().onlineSeconds, a.getValue().onlineSeconds);
                case MESSAGES -> (a, b) -> Integer.compare(b.getValue().messages, a.getValue().messages);
                case DEATHS -> (a, b) -> Integer.compare(b.getValue().deaths, a.getValue().deaths);
            };
            list.sort(cmp);
            return list.subList(0, Math.min(n, list.size()));
        }
    }

    /** 总记录数。 */
    @Override
    public int size() {
        synchronized (lock) {
            return players.size();
        }
    }

    /** 超出上限时淘汰在线时长最短的。 */
    private void trimIfNeeded() {
        if (players.size() <= MAX_PLAYERS) {
            return;
        }
        List<Map.Entry<String, Entry>> list = new ArrayList<>(players.entrySet());
        list.sort(Comparator.comparingLong(e -> e.getValue().onlineSeconds));
        int remove = players.size() - MAX_PLAYERS;
        for (int i = 0; i < remove; i++) {
            players.remove(list.get(i).getKey());
        }
    }

    /** 把内存状态写进基类的 data 结构（save() 会整体序列化）。 */
    private void flushLocked() {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, Entry> e : players.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("online_seconds", e.getValue().onlineSeconds);
            o.addProperty("messages", e.getValue().messages);
            o.addProperty("deaths", e.getValue().deaths);
            obj.add(e.getKey(), o);
        }
        data.put("players", obj);
    }

    /** 落盘（调用方必须已持有 lock）。 */
    private void saveLocked() {
        flushLocked();
        save();
    }
}
