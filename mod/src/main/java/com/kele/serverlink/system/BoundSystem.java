package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 绑定系统：QQ 账号 ↔ 游戏 ID 互绑。
 *
 * <p>数据模型（与旧 MCDR 插件的 players.json 保持一致，便于迁移）：
 * <pre>
 * {
 *   "Steve": {
 *     "name": "Steve",
 *     "java_name": ["Steve"],
 *     "bedrock_name": [],
 *     "accounts": {"QQ": ["123456789"]},
 *     "properties": {}
 *   }
 * }
 * </pre>
 *
 * <p><b>写入必须原子</b>：先写临时文件再 {@code ATOMIC_MOVE} 替换 —— 否则
 * 写到一半掉电会把绑定数据写坏，用户辛苦绑定的关系全丢。
 */
public final class BoundSystem {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Bound");

    /** 单个玩家的绑定数据。 */
    public static final class Player {
        /** 玩家主名称。 */
        public String name = "";
        /** Java 版名称列表。 */
        public final List<String> javaName = new ArrayList<>();
        /** 基岩版名称列表。 */
        public final List<String> bedrockName = new ArrayList<>();
        /** 平台 → 账号 id 列表。 */
        public final Map<String, List<String>> accounts = new LinkedHashMap<>();
        /** 自定义属性。 */
        public final Map<String, String> properties = new LinkedHashMap<>();

        public void addName(String playerName, boolean isBedrock) {
            List<String> target = isBedrock ? bedrockName : javaName;
            if (!target.contains(playerName)) {
                target.add(playerName);
            }
        }

        public void addAccount(String platform, String accountId) {
            List<String> list = accounts.computeIfAbsent(platform, k -> new ArrayList<>());
            if (!list.contains(accountId)) {
                list.add(accountId);
            }
        }

        public void removeAccount(String platform, String accountId) {
            List<String> list = accounts.get(platform);
            if (list != null) {
                list.remove(accountId);
                if (list.isEmpty()) {
                    accounts.remove(platform);
                }
            }
        }

        /** 取显示名：优先 Java 名 → 基岩名 → 主名称。 */
        public String displayName() {
            if (!javaName.isEmpty()) {
                return javaName.get(0);
            }
            if (!bedrockName.isEmpty()) {
                return bedrockName.get(0);
            }
            return name;
        }
    }

    /** 数据文件路径。 */
    private final Path dataPath;
    /** 主名称 → 玩家数据。 */
    private final Map<String, Player> players = new LinkedHashMap<>();
    /** 平台+账号 → 主名称（反查索引）。 */
    private final Map<String, String> accountIndex = new LinkedHashMap<>();
    /** 锁：绑定/解绑/查询并发安全。 */
    private final Object lock = new Object();

    public BoundSystem(Path dataPath) {
        this.dataPath = dataPath;
    }

    public Path getDataPath() {
        return dataPath;
    }

    // ------------------------------------------------------------------ //
    // 持久化
    // ------------------------------------------------------------------ //

    /** 从磁盘加载。 */
    public void load() {
        synchronized (lock) {
            players.clear();
            accountIndex.clear();
            if (dataPath == null || !Files.exists(dataPath)) {
                return;
            }
            try {
                String text = Files.readString(dataPath, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                for (String key : root.keySet()) {
                    JsonElement elem = root.get(key);
                    if (!elem.isJsonObject()) {
                        continue;
                    }
                    Player p = fromJson(elem.getAsJsonObject());
                    p.name = p.name.isEmpty() ? key : p.name;
                    players.put(key, p);
                    indexPlayer(p);
                }
                LOGGER.info("[绑定] 已加载 {} 个玩家绑定", players.size());
            } catch (Exception e) {
                LOGGER.error("[绑定] 加载绑定数据失败: {}", e.toString());
            }
        }
    }

    /** 原子写盘。 */
    public void save() {
        if (dataPath == null) {
            return;
        }
        synchronized (lock) {
            try {
                Path parent = dataPath.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                JsonObject root = new JsonObject();
                for (Map.Entry<String, Player> e : players.entrySet()) {
                    root.add(e.getKey(), toJson(e.getValue()));
                }
                Path tmp = dataPath.resolveSibling(dataPath.getFileName() + ".tmp");
                Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, dataPath,
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    // 部分文件系统不支持原子移动，退化为普通替换
                    Files.move(tmp, dataPath, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                LOGGER.error("[绑定] 保存绑定数据失败: {}", e.toString());
            }
        }
    }

    private static Player fromJson(JsonObject obj) {
        Player p = new Player();
        p.name = getString(obj, "name", "");
        JsonArray javaArr = obj.has("java_name") && obj.get("java_name").isJsonArray()
                ? obj.getAsJsonArray("java_name") : new JsonArray();
        for (JsonElement e : javaArr) {
            p.javaName.add(e.getAsString());
        }
        JsonArray bedrockArr = obj.has("bedrock_name") && obj.get("bedrock_name").isJsonArray()
                ? obj.getAsJsonArray("bedrock_name") : new JsonArray();
        for (JsonElement e : bedrockArr) {
            p.bedrockName.add(e.getAsString());
        }
        if (obj.has("accounts") && obj.get("accounts").isJsonObject()) {
            JsonObject accounts = obj.getAsJsonObject("accounts");
            for (String platform : accounts.keySet()) {
                JsonElement arr = accounts.get(platform);
                if (!arr.isJsonArray()) {
                    continue;
                }
                List<String> list = new ArrayList<>();
                for (JsonElement e : arr.getAsJsonArray()) {
                    list.add(e.getAsString());
                }
                p.accounts.put(platform, list);
            }
        }
        if (obj.has("properties") && obj.get("properties").isJsonObject()) {
            JsonObject props = obj.getAsJsonObject("properties");
            for (String key : props.keySet()) {
                JsonElement v = props.get(key);
                p.properties.put(key, v.isJsonPrimitive() ? v.getAsString() : v.toString());
            }
        }
        return p;
    }

    private static JsonObject toJson(Player p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.name);
        JsonArray javaArr = new JsonArray();
        for (String s : p.javaName) {
            javaArr.add(s);
        }
        o.add("java_name", javaArr);
        JsonArray bedrockArr = new JsonArray();
        for (String s : p.bedrockName) {
            bedrockArr.add(s);
        }
        o.add("bedrock_name", bedrockArr);
        JsonObject accounts = new JsonObject();
        for (Map.Entry<String, List<String>> e : p.accounts.entrySet()) {
            JsonArray arr = new JsonArray();
            for (String s : e.getValue()) {
                arr.add(s);
            }
            accounts.add(e.getKey(), arr);
        }
        o.add("accounts", accounts);
        JsonObject props = new JsonObject();
        for (Map.Entry<String, String> e : p.properties.entrySet()) {
            props.addProperty(e.getKey(), e.getValue());
        }
        o.add("properties", props);
        return o;
    }

    private static String getString(JsonObject obj, String key, String def) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return def;
        }
        return obj.get(key).getAsString();
    }

    private void indexPlayer(Player p) {
        for (Map.Entry<String, List<String>> e : p.accounts.entrySet()) {
            for (String acc : e.getValue()) {
                accountIndex.put(indexKey(e.getKey(), acc), p.name);
            }
        }
    }

    private static String indexKey(String platform, String accountId) {
        return platform + ":" + accountId;
    }

    // ------------------------------------------------------------------ //
    // 绑定 / 解绑
    // ------------------------------------------------------------------ //

    /**
     * 绑定账号到游戏 ID。
     *
     * @param platform 平台标识（如 {@code QQ}）
     * @param accountId 账号 id（QQ 号）
     * @param playerName 游戏 ID
     * @param isBedrock 是否基岩版
     * @return 绑定的玩家数据；失败返回 {@code null}
     */
    public Player bind(String platform, String accountId, String playerName, boolean isBedrock) {
        synchronized (lock) {
            // 该账号已绑到别的玩家 → 先解绑（换绑语义）
            String existing = accountIndex.get(indexKey(platform, accountId));
            if (existing != null && !existing.equals(playerName)) {
                Player old = players.get(existing);
                if (old != null) {
                    old.removeAccount(platform, accountId);
                    accountIndex.remove(indexKey(platform, accountId));
                    // 旧玩家没有其它账号了 → 整个删除
                    if (old.accounts.isEmpty()) {
                        players.remove(existing);
                    }
                }
            }

            Player player = players.computeIfAbsent(playerName, k -> {
                Player np = new Player();
                np.name = k;
                return np;
            });
            player.addName(playerName, isBedrock);
            player.addAccount(platform, accountId);
            accountIndex.put(indexKey(platform, accountId), playerName);
            save();
            return player;
        }
    }

    /**
     * 解绑。
     *
     * @param platform 平台标识
     * @param accountId 账号 id；传 {@code null} 表示按游戏 ID 解绑
     * @param playerName 游戏 ID；传 {@code null} 表示按账号解绑
     * @return 是否解绑成功
     */
    public boolean unbind(String platform, String accountId, String playerName) {
        synchronized (lock) {
            String target = playerName;
            if (target == null && accountId != null) {
                target = accountIndex.get(indexKey(platform, accountId));
            }
            if (target == null) {
                return false;
            }
            Player player = players.get(target);
            if (player == null) {
                return false;
            }
            if (accountId != null) {
                player.removeAccount(platform, accountId);
                accountIndex.remove(indexKey(platform, accountId));
            } else {
                // 按游戏 ID 解绑：清掉该玩家所有账号
                for (List<String> list : player.accounts.values()) {
                    for (String acc : list) {
                        accountIndex.remove(indexKey(platform, acc));
                    }
                }
                player.accounts.remove(platform);
            }
            if (player.accounts.isEmpty()) {
                players.remove(target);
            }
            save();
            return true;
        }
    }

    // ------------------------------------------------------------------ //
    // 查询
    // ------------------------------------------------------------------ //

    /** 按账号 id 查玩家。 */
    public Player findByAccount(String platform, String accountId) {
        synchronized (lock) {
            String name = accountIndex.get(indexKey(platform, accountId));
            return name == null ? null : players.get(name);
        }
    }

    /** 按游戏 ID 查玩家。 */
    public Player findByName(String playerName) {
        synchronized (lock) {
            return players.get(playerName);
        }
    }

    /**
     * 游戏名是否已被**其他**账号绑定（旧插件 is_name_bound_by_other_user
     * 等价实现）。
     *
     * <p>为什么必须查：不查的话两个 QQ 可以绑同一个游戏 ID —— 白名单
     * 加白/显示名解析会出现歧义（谁的绑定算数？），且解绑一个时无法判断
     * 另一个的绑定关系是否还成立。同一账号重复绑同名是允许的（幂等）。
     *
     * @param playerName 游戏 ID
     * @param platform   平台
     * @param accountId  发起绑定的账号
     * @return 被其他账号占用返回 {@code true}
     */
    public boolean isNameBoundByOther(String playerName, String platform, String accountId) {
        if (playerName == null || playerName.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            Player existing = players.get(playerName);
            if (existing == null) {
                return false;
            }
            List<String> accounts = existing.accounts.get(platform);
            if (accounts == null || accounts.isEmpty()) {
                return false;
            }
            // 同一账号重复绑 → 允许（幂等）；其他账号 → 占用
            return !accounts.contains(accountId);
        }
    }

    /** 全部玩家。 */
    public List<Player> allPlayers() {
        synchronized (lock) {
            return new ArrayList<>(players.values());
        }
    }

    /** 已绑定玩家数。 */
    public int size() {
        synchronized (lock) {
            return players.size();
        }
    }

    /** 某账号已绑定的游戏 ID 集合（用于白名单批量加白）。 */
    public Set<String> playerNamesOf(String platform, String accountId) {
        synchronized (lock) {
            Set<String> out = new LinkedHashSet<>();
            String name = accountIndex.get(indexKey(platform, accountId));
            if (name == null) {
                return out;
            }
            Player p = players.get(name);
            if (p == null) {
                return out;
            }
            out.addAll(p.javaName);
            out.addAll(p.bedrockName);
            if (out.isEmpty()) {
                out.add(p.name);
            }
            return out;
        }
    }
}
