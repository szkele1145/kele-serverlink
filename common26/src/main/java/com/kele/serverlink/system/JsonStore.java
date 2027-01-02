package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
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
 * <p><b>原子写盘</b>：唯一临时文件 + fsync + {@code ATOMIC_MOVE} 替换 ——
 * 固定 {@code .tmp} 文件名会被并发保存互截、也可能被预置符号链接劫持；
 * 写到一半掉电不会把数据写坏。目标是符号链接时写其指向的真实文件。
 *
 * <p><b>失败上报</b>：{@link #save()} 返回是否成功并记录
 * {@link #getLastSaveError()}，不再吞异常报成功；需要异常的调用方用
 * {@link #saveOrThrow()}。加载失败保留内存数据，且下一次保存前会先把
 * 损坏文件备份为 {@code .corrupt-*}，不会直接覆盖毁掉可恢复数据。
 */
public class JsonStore {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Store");

    private final Path file;
    /** 键 → 值（值的类型由子类决定）。 */
    protected final Map<String, Object> data = new LinkedHashMap<>();
    /** 锁：保证读改写原子。 */
    protected final Object lock = new Object();

    /** 上次加载是否成功（文件不存在也算成功，视为空数据）。 */
    private volatile boolean lastLoadSucceeded = true;
    private volatile String lastLoadError;
    private volatile String lastSaveError;
    /** 加载失败后尚未备份的损坏文件，保存前必须先备份。 */
    private volatile boolean corruptFilePendingBackup;

    public JsonStore(Path file) {
        this.file = file;
    }

    public Path getFile() {
        return file;
    }

    public boolean lastLoadSucceeded() {
        return lastLoadSucceeded;
    }

    public String getLastLoadError() {
        return lastLoadError;
    }

    public String getLastSaveError() {
        return lastSaveError;
    }

    /**
     * 从磁盘加载。文件损坏时**不清空**已有内存数据，并置失败标志，
     * 子类应据此保留自己的内存状态（见 {@link #lastLoadSucceeded()}）。
     */
    public void load() {
        synchronized (lock) {
            if (file == null) {
                lastLoadSucceeded = true;
                lastLoadError = null;
                return;
            }
            if (!Files.exists(file)) {
                data.clear();
                lastLoadSucceeded = true;
                lastLoadError = null;
                corruptFilePendingBackup = false;
                return;
            }
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                JsonObject root = parseObjectStrict(text);
                // 先全部解析进临时表，成功后才替换内存，坏数据不毁全部。
                Map<String, Object> loaded = new LinkedHashMap<>();
                for (String key : root.keySet()) {
                    loaded.put(key, root.get(key));
                }
                data.clear();
                data.putAll(loaded);
                lastLoadSucceeded = true;
                lastLoadError = null;
                corruptFilePendingBackup = false;
                LOGGER.info("[存储] 已加载 {} 条（{}）", data.size(), file.getFileName());
            } catch (Exception e) {
                lastLoadSucceeded = false;
                lastLoadError = e.toString();
                corruptFilePendingBackup = true;
                LOGGER.error("[存储] 加载失败，保留内存数据（{}）: {}",
                        file.getFileName(), e.toString());
            }
        }
    }

    /** 严格解析 JSON 对象：拒绝尾随内容、重复键与过深嵌套。 */
    private static JsonObject parseObjectStrict(String text) throws IOException {
        if (text == null || text.isBlank()) {
            throw new IOException("文件为空");
        }
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(false);
            JsonElement el = readElement(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("JSON 后有尾随内容");
            }
            if (!el.isJsonObject()) {
                throw new IOException("顶层不是 JSON 对象");
            }
            return el.getAsJsonObject();
        }
    }

    private static JsonElement readElement(JsonReader reader, int depth) throws IOException {
        if (depth > 100) {
            throw new IOException("JSON 嵌套过深");
        }
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                JsonObject obj = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (obj.has(name)) {
                        throw new IOException("重复的键: " + name);
                    }
                    obj.add(name, readElement(reader, depth + 1));
                }
                reader.endObject();
                return obj;
            }
            case BEGIN_ARRAY -> {
                JsonArray arr = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    arr.add(readElement(reader, depth + 1));
                }
                reader.endArray();
                return arr;
            }
            case STRING -> {
                return new JsonPrimitive(reader.nextString());
            }
            case NUMBER -> {
                String raw = reader.nextString();
                try {
                    return new JsonPrimitive(Long.parseLong(raw));
                } catch (NumberFormatException e) {
                    return new JsonPrimitive(Double.parseDouble(raw));
                }
            }
            case BOOLEAN -> {
                return new JsonPrimitive(reader.nextBoolean());
            }
            case NULL -> {
                reader.nextNull();
                return JsonNull.INSTANCE;
            }
            default -> throw new IOException("意外的 JSON token: " + reader.peek());
        }
    }

    /**
     * 原子写盘。
     *
     * @return 是否成功；失败时记录 {@link #getLastSaveError()} 并打日志，
     *         调用方必须据此回滚/提示，不能当成功处理
     */
    public boolean save() {
        if (file == null) {
            lastSaveError = null;
            return true;
        }
        synchronized (lock) {
            try {
                saveLockedOrThrow();
                lastSaveError = null;
                return true;
            } catch (Exception e) {
                lastSaveError = e.toString();
                LOGGER.error("[存储] 保存失败（{}）: {}", file.getFileName(), e.toString());
                return false;
            }
        }
    }

    /** 同 {@link #save()}，但失败抛异常给需要上报的调用方。 */
    public void saveOrThrow() throws IOException {
        if (file == null) {
            return;
        }
        synchronized (lock) {
            try {
                saveLockedOrThrow();
                lastSaveError = null;
            } catch (IOException e) {
                lastSaveError = e.toString();
                throw e;
            }
        }
    }

    private void saveLockedOrThrow() throws IOException {
        Path dest = file.toAbsolutePath();
        if (Files.isSymbolicLink(dest)) {
            dest = dest.toRealPath();
        }
        Path parent = dest.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        if (corruptFilePendingBackup && Files.exists(dest)) {
            // 加载失败的文件可能是用户手改坏的，覆盖前先留一份可恢复副本；
            // 备份失败则拒绝覆盖，宁可保存失败也不能毁数据。
            Path backup = dest.resolveSibling(dest.getFileName() + ".corrupt-"
                    + System.currentTimeMillis() + "-" + java.util.UUID.randomUUID());
            Files.copy(dest, backup);
            LOGGER.warn("[存储] 损坏文件已备份为 {}，现写入新数据", backup.getFileName());
            corruptFilePendingBackup = false;
            lastLoadSucceeded = true;
            lastLoadError = null;
        }
        JsonObject root = new JsonObject();
        for (Map.Entry<String, Object> e : data.entrySet()) {
            root.add(e.getKey(), toJson(e.getValue()));
        }
        byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
        Path tmp = Files.createTempFile(parent, dest.getFileName() + ".", ".tmp");
        try {
            try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            }
            try {
                Files.move(tmp, dest,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** 值 → JSON。 */
    protected static JsonElement toJson(Object value) {
        if (value == null) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof JsonElement) {
            return (JsonElement) value;
        }
        // 标量**直接**输出原始 JSON 类型（不要包装成 {"text":...} /
        // {"num":...}）—— 包装会导致读写不对称：写盘 {"num":2}，读回来
        // 拿到的是对象而不是数字，调用方 Integer.parseInt 抛异常后回退
        // 默认值（真机验证抓到：todos.json 的 next_id 每次重启都被重置）。
        if (value instanceof String) {
            return new JsonPrimitive((String) value);
        }
        if (value instanceof Boolean) {
            return new JsonPrimitive((Boolean) value);
        }
        if (value instanceof Number) {
            return new JsonPrimitive((Number) value);
        }
        throw new IllegalArgumentException("不支持的存储值类型: " + value.getClass().getName());
    }

    /**
     * JSON → 值（字符串）。
     *
     * <p>兼容早期写盘的包装格式（{@code {"text":"..."}} / {@code {"num":2}} /
     * {@code {"flag":true}}）：老数据文件仍能被正确读回，不会因为升级
     * 就把已有数据当非法值丢掉。
     *
     * @return 字符串值；元素形态非法（数组/无包装键的对象）返回 {@code null}，
     *         调用方应跳过该条而不是毁掉全部
     */
    protected static String fromJsonString(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "";
        }
        if (e.isJsonPrimitive()) {
            return e.getAsString();
        }
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            for (String wrapKey : new String[]{"text", "num", "flag"}) {
                if (o.has(wrapKey) && o.get(wrapKey).isJsonPrimitive()) {
                    return o.get(wrapKey).getAsString();
                }
            }
        }
        return null;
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
