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
    /** 平台+账号 → 主名称集合（反查索引；一个账号可绑多个游戏 ID，
     *  如 Java + 基岩双绑，绑第二个不得删第一个）。 */
    private final Map<String, Set<String>> accountIndex = new LinkedHashMap<>();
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

    /** 从磁盘加载（单条坏数据只跳过该条；整体解析失败保留内存现状）。 */
    public void load() {
        synchronized (lock) {
            if (dataPath == null || !Files.exists(dataPath)) {
                players.clear();
                accountIndex.clear();
                return;
            }
            try {
                String text = Files.readString(dataPath, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                Map<String, Player> loaded = new LinkedHashMap<>();
                for (String key : root.keySet()) {
                    JsonElement elem = root.get(key);
                    if (!elem.isJsonObject()) {
                        continue;
                    }
                    try {
                        Player pl = fromJson(elem.getAsJsonObject());
                        pl.name = pl.name.isEmpty() ? key : pl.name;
                        loaded.put(key, pl);
                    } catch (Exception e) {
                        LOGGER.warn("[绑定] 跳过损坏的绑定条目 {}: {}", key, e.toString());
                    }
                }
                players.clear();
                players.putAll(loaded);
                accountIndex.clear();
                for (Player pl : players.values()) {
                    indexPlayer(pl);
                }
                LOGGER.info("[绑定] 已加载 {} 个玩家绑定", players.size());
            } catch (Exception e) {
                LOGGER.error("[绑定] 加载绑定数据失败（保留内存现状）: {}", e.toString());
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
                accountIndex.computeIfAbsent(indexKey(e.getKey(), acc),
                        k -> new LinkedHashSet<>()).add(p.name);
            }
        }
    }

    /** 从索引里摘掉「账号 → 某玩家」一条（不动该账号的其它绑定）。 */
    private void deindex(String platform, String accountId, String playerName) {
        String key = indexKey(platform, accountId);
        Set<String> set = accountIndex.get(key);
        if (set != null) {
            set.remove(playerName);
            if (set.isEmpty()) {
                accountIndex.remove(key);
            }
        }
    }

    /** 按主名称精确或忽略大小写查找（MC 玩家名大小写不敏感）。 */
    private Player playerByNameLocked(String playerName) {
        if (playerName == null) {
            return null;
        }
        Player exact = players.get(playerName);
        if (exact != null) {
            return exact;
        }
        for (Player pl : players.values()) {
            if (pl.name.equalsIgnoreCase(playerName)
                    || pl.javaName.stream().anyMatch(playerName::equalsIgnoreCase)
                    || pl.bedrockName.stream().anyMatch(playerName::equalsIgnoreCase)) {
                return pl;
            }
        }
        return null;
    }

    /** 该玩家是否已被「除 (platform,accountId) 外的任意账号」占用（跨平台）。 */
    private boolean occupiedByOtherLocked(Player pl, String platform, String accountId) {
        for (Map.Entry<String, List<String>> e : pl.accounts.entrySet()) {
            for (String acc : e.getValue()) {
                if (!(e.getKey().equals(platform) && acc.equals(accountId))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String indexKey(String platform, String accountId) {
        return platform + ":" + accountId;
    }

    // ------------------------------------------------------------------ //
    // 绑定 / 解绑
    // ------------------------------------------------------------------ //

    /**
     * 绑定账号到游戏 ID（不删该账号已有的其它绑定：Java+基岩双绑保留）。
     *
     * <p>占用检查与绑定在同一临界区：游戏名已被**任意平台**的其它账号
     * 绑定（或大小写变体被占用）时返回 {@code null}，不抢绑。
     *
     * @return 绑定的玩家数据；被占用/参数非法返回 {@code null}
     */
    public Player bind(String platform, String accountId, String playerName, boolean isBedrock) {
        return bindWithLimit(platform, accountId, playerName, isBedrock, -1);
    }

    /**
     * 带上限的原子绑定：占用检查、上限检查与绑定同一临界区，
     * 并发下不能多绑同一名或超上限。
     *
     * @param limit 该账号此类（Java/基岩）最多绑几个；{@code <=0} 不限。
     *              已绑同名重复绑是幂等操作，不受上限影响。
     * @return 绑定的玩家数据；被占用/超上限/参数非法返回 {@code null}
     */
    public Player bindWithLimit(String platform, String accountId, String playerName,
                                boolean isBedrock, int limit) {
        if (platform == null || platform.isEmpty() || accountId == null || accountId.isEmpty()
                || playerName == null || playerName.isEmpty()) {
            return null;
        }
        synchronized (lock) {
            Player existing = playerByNameLocked(playerName);
            if (existing != null && occupiedByOtherLocked(existing, platform, accountId)) {
                return null;
            }
            boolean alreadyMine = existing != null
                    && existing.accounts.getOrDefault(platform, List.of()).contains(accountId);
            if (limit > 0 && !alreadyMine) {
                Set<String> names = new LinkedHashSet<>();
                for (Player pl : playersOfAccountLocked(platform, accountId)) {
                    names.addAll(isBedrock ? pl.bedrockName : pl.javaName);
                }
                // 同名已在自己名下（另一类型）不新增计数
                if (!names.contains(playerName) && names.size() >= limit) {
                    return null;
                }
            }
            Player player = existing;
            if (player == null) {
                player = new Player();
                player.name = playerName;
                players.put(playerName, player);
            }
            player.addName(player.name, isBedrock);
            player.addAccount(platform, accountId);
            accountIndex.computeIfAbsent(indexKey(platform, accountId),
                    k -> new LinkedHashSet<>()).add(player.name);
            save();
            return player;
        }
    }

    /**
     * 解绑（归属校验：账号只能解自己的绑定）。
     *
     * @param platform 平台标识
     * @param accountId 账号 id；传 {@code null} 表示按游戏 ID 强制解绑
     *                  （**仅限管理员调用方**，会清掉该玩家全部平台账号）
     * @param playerName 游戏 ID；传 {@code null} 表示解绑该账号的全部绑定
     * @return 是否实际解绑了至少一条
     */
    public boolean unbind(String platform, String accountId, String playerName) {
        synchronized (lock) {
            if (accountId == null) {
                // 管理员强制按游戏 ID 解绑
                Player player = playerByNameLocked(playerName);
                if (player == null) {
                    return false;
                }
                for (Map.Entry<String, List<String>> e : player.accounts.entrySet()) {
                    for (String acc : e.getValue()) {
                        deindex(e.getKey(), acc, player.name);
                    }
                }
                players.values().removeIf(pl -> pl == player);
                save();
                return true;
            }
            List<Player> targets = new ArrayList<>();
            if (playerName != null) {
                Player player = playerByNameLocked(playerName);
                // 归属校验：不是自己的绑定一律拒绝，绝不删他人索引/移白
                if (player == null || !player.accounts
                        .getOrDefault(platform, List.of()).contains(accountId)) {
                    return false;
                }
                targets.add(player);
            } else {
                targets.addAll(playersOfAccountLocked(platform, accountId));
                if (targets.isEmpty()) {
                    return false;
                }
            }
            boolean changed = false;
            for (Player player : targets) {
                player.removeAccount(platform, accountId);
                deindex(platform, accountId, player.name);
                if (player.accounts.isEmpty()) {
                    players.values().removeIf(pl -> pl == player);
                }
                changed = true;
            }
            if (changed) {
                save();
            }
            return changed;
        }
    }

    // ------------------------------------------------------------------ //
    // 查询
    // ------------------------------------------------------------------ //

    private List<Player> playersOfAccountLocked(String platform, String accountId) {
        List<Player> out = new ArrayList<>();
        Set<String> names = accountIndex.get(indexKey(platform, accountId));
        if (names != null) {
            for (String name : names) {
                Player pl = players.get(name);
                if (pl == null) {
                    // 索引存主名称、map key 可能不同（旧数据）→ 按主名称扫
                    for (Player cand : players.values()) {
                        if (cand.name.equals(name)) {
                            pl = cand;
                            break;
                        }
                    }
                }
                if (pl != null && !out.contains(pl)) {
                    out.add(pl);
                }
            }
        }
        return out;
    }

    /** 按账号 id 查玩家（多绑时返回第一个；全部见 {@link #findAllByAccount}）。 */
    public Player findByAccount(String platform, String accountId) {
        synchronized (lock) {
            List<Player> all = playersOfAccountLocked(platform, accountId);
            return all.isEmpty() ? null : all.get(0);
        }
    }

    /** 按账号 id 查全部绑定玩家（Java+基岩双绑等）。 */
    public List<Player> findAllByAccount(String platform, String accountId) {
        synchronized (lock) {
            return playersOfAccountLocked(platform, accountId);
        }
    }

    /** 按游戏 ID 查玩家（忽略大小写）。 */
    public Player findByName(String playerName) {
        synchronized (lock) {
            return playerByNameLocked(playerName);
        }
    }

    /**
     * 游戏名是否已被**其他**账号绑定（跨平台检查：QQ 绑了的名字，
     * Telegram/Discord 的别的账号也不能再绑；大小写变体同样算占用）。
     * 同一账号重复绑同名允许（幂等）。
     */
    public boolean isNameBoundByOther(String playerName, String platform, String accountId) {
        if (playerName == null || playerName.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            Player existing = playerByNameLocked(playerName);
            return existing != null && occupiedByOtherLocked(existing, platform, accountId);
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

    /** 某账号已绑定的游戏 ID 集合（多绑取并集，用于白名单批量加白/移白）。 */
    public Set<String> playerNamesOf(String platform, String accountId) {
        synchronized (lock) {
            Set<String> out = new LinkedHashSet<>();
            for (Player pl : playersOfAccountLocked(platform, accountId)) {
                out.addAll(pl.javaName);
                out.addAll(pl.bedrockName);
                if (pl.javaName.isEmpty() && pl.bedrockName.isEmpty()) {
                    out.add(pl.name);
                }
            }
            return out;
        }
    }
}
