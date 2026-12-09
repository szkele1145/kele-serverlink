package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.config.YamlConfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 活跃白名单（原版 {@code ActiveWhiteListSystem} 的等价实现）。
 *
 * <p>与服务器白名单（{@code whitelist.json}）**不是一回事**：这里是一份
 * 「标记为活跃」的玩家名单，原版用途是在「不活跃检查」里豁免这些玩家
 * （长期不登录也不提醒/不移除）。mod 里同时作为管理员的快速标记名单。
 *
 * <p>数据存 {@code active_whitelist.json}：{@code {"players": ["Steve"]}}。
 */
public final class ActiveWhiteList extends JsonStore {

    private final List<String> players = new ArrayList<>();

    public ActiveWhiteList(Path file) {
        super(file);
    }

    @Override
    public void load() {
        super.load();
        synchronized (lock) {
            players.clear();
            Object raw = data.get("players");
            if (raw instanceof com.google.gson.JsonElement
                    && ((com.google.gson.JsonElement) raw).isJsonArray()) {
                for (com.google.gson.JsonElement e
                        : ((com.google.gson.JsonElement) raw).getAsJsonArray()) {
                    if (e != null && !e.isJsonNull()) {
                        String s = e.getAsString();
                        if (!s.isEmpty()) {
                            players.add(s);
                        }
                    }
                }
            }
        }
    }

    /** 加入名单。 */
    public boolean add(String player) {
        if (player == null || player.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            // 大小写不敏感去重：MC 玩家名大小写固定，但配置手填容易差一个字母
            for (String p : players) {
                if (p.equalsIgnoreCase(player)) {
                    return false;
                }
            }
            players.add(player);
            saveLocked();
            return true;
        }
    }

    /** 移出名单。 */
    public boolean remove(String player) {
        if (player == null || player.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            boolean removed = players.removeIf(p -> p.equalsIgnoreCase(player));
            if (removed) {
                saveLocked();
            }
            return removed;
        }
    }

    /** 是否在名单里。 */
    public boolean contains(String player) {
        if (player == null || player.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            for (String p : players) {
                if (p.equalsIgnoreCase(player)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 全部名单（副本）。 */
    public List<String> all() {
        synchronized (lock) {
            return new ArrayList<>(players);
        }
    }

    /** 名单大小。 */
    @Override
    public int size() {
        synchronized (lock) {
            return players.size();
        }
    }

    private void saveLocked() {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (String p : players) {
            arr.add(p);
        }
        data.put("players", arr);
        save();
    }

    /** 命令：{@code #活跃白名单 [添加|删除|列表] [玩家]}。 */
    public String handleCommand(String args) {
        String arg = args == null ? "" : args.trim();
        if (arg.isEmpty() || arg.equals("列表") || arg.equals("list")) {
            List<String> list = all();
            if (list.isEmpty()) {
                return Lang.t("k.ad0f5f78f8");
            }
            return Lang.t("k.a71c1d5c06") + list.size() + Lang.t("k.d97409b890") + String.join("\n· ", list);
        }
        String[] parts = arg.split("\\s+", 2);
        String sub = parts[0];
        String name = parts.length > 1 ? parts[1].trim() : "";
        if (name.isEmpty()) {
            return Lang.t("k.05e48de4dc");
        }
        if (sub.equals("添加") || sub.equals("add")) {
            return add(name) ? Lang.t("k.b8cf21f280") + name : Lang.t("k.f3fc76e8e3");
        }
        if (sub.equals("删除") || sub.equals("remove")) {
            return remove(name) ? Lang.t("k.33146310b8") + name : Lang.t("k.39a7e1229c");
        }
        return Lang.t("k.d589dd5909");
    }
}
