package com.kele.serverlink.system;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.kele.serverlink.util.KeleFileLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 群显示名（{@code config/keleserverlink/group_names.json}）。
 *
 * <p>为什么单独存文件、不写进 {@code config.yml}：
 * <ul>
 *   <li>写 config.yml 会把用户手写的分段式注释整体抹掉（MiniYaml.dump 不含注释）；</li>
 *   <li>群名是运行期通过 {@code #设置群名} 逐步积累的数据，不属于「用户手写配置」。</li>
 * </ul>
 *
 * <p>键用**收到的群号原样**（官方模式下是虚拟号，外部 OneBot 是真实群号），
 * 这样两种模式都不用做额外映射就能命中。
 */
public class GroupNames {

    private static final KeleFileLog LOGGER = KeleFileLog.get("GroupNames");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private final Map<String, String> names = new ConcurrentHashMap<>();

    public GroupNames(Path dataDir) {
        this.file = dataDir.resolve("group_names.json");
        load();
    }

    private synchronized void load() {
        try {
            if (!Files.exists(file)) {
                return;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, String> parsed = GSON.fromJson(text,
                    new TypeToken<Map<String, String>>() {
                    }.getType());
            if (parsed != null) {
                names.clear();
                names.putAll(parsed);
            }
            LOGGER.info("[群名] 已加载 {} 条群名", names.size());
        } catch (Exception e) {
            LOGGER.warn("[群名] 读取失败（忽略）：{}", e.toString());
        }
    }

    /** 原子写盘。 */
    public synchronized void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(names), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.warn("[群名] 保存失败：{}", e.toString());
        }
    }

    /** 取群名；没设置返回 {@code null}。 */
    public String get(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return null;
        }
        return names.get(groupId);
    }

    /** 设置群名（{@code null} 或空串表示删除）。 */
    public void set(String groupId, String name) {
        if (groupId == null || groupId.isEmpty()) {
            return;
        }
        if (name == null || name.trim().isEmpty()) {
            names.remove(groupId);
        } else {
            names.put(groupId, name.trim());
        }
        save();
    }

    public int size() {
        return names.size();
    }
}
