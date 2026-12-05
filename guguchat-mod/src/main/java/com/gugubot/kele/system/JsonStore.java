package com.gugubot.kele.system;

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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 持久化 JSON 存储基类。
 *
 * <p>违禁词、关键词、待办等系统都需要「一个 JSON 文件 + 内存 Map +
 * 原子写盘」，这里抽出共用实现，避免每个系统各写一遍（各写一遍的代价：
 * 原子写盘、并发保护、加载容错这几处最容易漏，其中漏任何一处都会导致
 * 「写坏文件丢数据」或「并发覆盖」）。
 *
 * <p><b>原子写盘</b>：先写临时文件再 {@code ATOMIC_MOVE} 替换 —— 写到
 * 一半掉电不会把数据写坏。部分文件系统不支持原子移动时退化为普通替换。
 */
public class JsonStore {

    private static final Logger LOGGER = LoggerFactory.getLogger("KeleServerLink/Store");

    private final Path file;
    /** 键 → 值（值的类型由子类决定）。 */
    protected final Map<String, Object> data = new LinkedHashMap<>();
    /** 锁：保证读改写原子。 */
    protected final Object lock = new Object();

    public JsonStore(Path file) {
        this.file = file;
    }

    public Path getFile() {
        return file;
    }

    /** 从磁盘加载（容错：文件损坏时只记错误，不清空内存数据）。 */
    public void load() {
        synchronized (lock) {
            if (file == null || !Files.exists(file)) {
                return;
            }
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                data.clear();
                for (String key : root.keySet()) {
                    data.put(key, root.get(key));
                }
                LOGGER.info("[存储] 已加载 {} 条（{}）", data.size(), file.getFileName());
            } catch (Exception e) {
                // 故意**不清空**已有内存数据：文件损坏时保留当前状态，
                // 至少本次运行还能用；下一次成功写盘会修复文件。
                LOGGER.error("[存储] 加载失败（{}）: {}", file.getFileName(), e.toString());
            }
        }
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
                for (Map.Entry<String, Object> e : data.entrySet()) {
                    root.add(e.getKey(), toJson(e.getValue()));
                }
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, file,
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                LOGGER.error("[存储] 保存失败（{}）: {}", file.getFileName(), e.toString());
            }
        }
    }

    /** 值 → JSON。 */
    protected static JsonElement toJson(Object value) {
        if (value == null) {
            return com.google.gson.JsonNull.INSTANCE;
        }
        if (value instanceof JsonElement) {
            return (JsonElement) value;
        }
        if (value instanceof String) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("text", (String) value);
            return o;
        }
        if (value instanceof Boolean) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("flag", (Boolean) value);
            return o;
        }
        if (value instanceof Integer || value instanceof Long) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("num", ((Number) value).longValue());
            return o;
        }
        return com.google.gson.JsonParser.parseString(String.valueOf(value));
    }

    /** JSON → 值（字符串）。 */
    protected static String fromJsonString(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "";
        }
        if (e.isJsonPrimitive()) {
            return e.getAsString();
        }
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("text")) {
                return o.get("text").getAsString();
            }
        }
        return e.toString();
    }

    /** 条目数。 */
    public int size() {
        synchronized (lock) {
            return data.size();
        }
    }

    /** 所有键。 */
    public java.util.Set<String> keys() {
        synchronized (lock) {
            return new java.util.LinkedHashSet<>(data.keySet());
        }
    }
}
