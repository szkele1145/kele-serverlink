package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 待办事项系统（群内协作）。
 *
 * <p>每条待办有唯一 id、创建者、内容、完成状态、创建时间。
 *
 * <p>数据格式：
 * <pre>
 * {
 *   "next_id": 3,
 *   "todos": {
 *     "1": {"creator": "123456", "text": "修 bug", "done": false, "created": 1700000000}
 *   }
 * }
 * </pre>
 */
public final class TodoSystem extends JsonStore {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Todo");

    /** 单条待办。 */
    public static final class Todo {
        /** 创建者（QQ 号）。 */
        public String creator = "";
        /** 内容。 */
        public String text = "";
        /** 是否已完成。 */
        public boolean done;
        /** 创建时间（秒）。 */
        public long created;

        public Todo(String creator, String text) {
            this.creator = creator == null ? "" : creator;
            this.text = text == null ? "" : text;
            this.created = System.currentTimeMillis() / 1000;
        }

        static Todo fromJson(JsonObject o) {
            // 字段级容错：某字段类型写坏只丢该字段，不毁整条/全部待办。
            Todo t = new Todo(stringOf(o, "creator"), stringOf(o, "text"));
            JsonElement done = o.get("done");
            if (done != null && done.isJsonPrimitive()) {
                try {
                    t.done = done.getAsBoolean();
                } catch (Exception e) {
                    t.done = Boolean.parseBoolean(done.getAsString());
                }
            }
            JsonElement created = o.get("created");
            if (created != null && created.isJsonPrimitive()) {
                try {
                    t.created = created.getAsLong();
                } catch (Exception e) {
                    t.created = 0L;
                }
            }
            return t;
        }

        private static String stringOf(JsonObject o, String key) {
            JsonElement e = o.get(key);
            return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("creator", creator);
            o.addProperty("text", text);
            o.addProperty("done", done);
            o.addProperty("created", created);
            return o;
        }
    }

    /** 待办 id → 待办。 */
    private final Map<String, Todo> todos = new LinkedHashMap<>();
    /** 下一个可用 id。 */
    private int nextId = 1;

    public TodoSystem(Path file) {
        super(file);
    }

    @Override
    public void load() {
        super.load();
        if (!lastLoadSucceeded()) {
            LOGGER.warn("[待办] 加载失败，保留内存中的 {} 条", todos.size());
            return;
        }
        synchronized (lock) {
            // 先建临时表，单条坏数据只跳过该条，不毁全部。
            Map<String, Todo> loaded = new LinkedHashMap<>();
            int loadedNext = 1;
            Object nextRaw = data.get("next_id");
            if (nextRaw instanceof JsonElement nextEl && !nextEl.isJsonNull()) {
                try {
                    String text = fromJsonString(nextEl);
                    loadedNext = text == null ? 1 : Integer.parseInt(text.trim());
                } catch (Exception e) {
                    LOGGER.warn("[待办] next_id 非法（{}），按已有 id 推导", nextEl);
                    loadedNext = 1;
                }
            }
            int maxId = 0;
            int skipped = 0;
            Object todosRaw = data.get("todos");
            if (todosRaw instanceof JsonElement todosEl && todosEl.isJsonObject()) {
                JsonObject obj = todosEl.getAsJsonObject();
                for (String key : obj.keySet()) {
                    JsonElement v = obj.get(key);
                    if (key == null || key.isEmpty() || !v.isJsonObject()) {
                        skipped++;
                        continue;
                    }
                    try {
                        loaded.put(key, Todo.fromJson(v.getAsJsonObject()));
                    } catch (Exception e) {
                        skipped++;
                        continue;
                    }
                    try {
                        maxId = Math.max(maxId, Integer.parseInt(key));
                    } catch (NumberFormatException ignored) {
                        // 非数字 key：保留条目，不影响 next_id 推导
                    }
                }
            } else if (todosRaw != null) {
                skipped++;
            }
            todos.clear();
            todos.putAll(loaded);
            long derived = (long) maxId + 1;
            long wanted = Math.max(loadedNext, derived);
            nextId = (int) Math.min(wanted, Integer.MAX_VALUE);
            if (nextId < 1) {
                nextId = 1;
            }
            LOGGER.info("[待办] 已加载 {} 条待办，下一个 id={}{}", todos.size(), nextId,
                    skipped > 0 ? "（跳过 " + skipped + " 条坏数据）" : "");
        }
    }

    @Override
    public boolean save() {
        synchronized (lock) {
            data.clear();
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, Todo> e : todos.entrySet()) {
                obj.add(e.getKey(), e.getValue().toJson());
            }
            data.put("next_id", nextId);
            data.put("todos", obj);
            return super.save();
        }
    }

    /**
     * 添加一条待办。
     *
     * @param creator 创建者
     * @param text    内容
     * @return 新待办的 id
     */
    public String add(String creator, String text) {
        synchronized (lock) {
            if (nextId >= Integer.MAX_VALUE && todos.containsKey(String.valueOf(nextId))) {
                return null;
            }
            String id = String.valueOf(nextId);
            int beforeNext = nextId;
            nextId = nextId >= Integer.MAX_VALUE ? nextId : nextId + 1;
            todos.put(id, new Todo(creator, text));
            if (!save()) {
                // 保存失败回滚，不报假成功（调用方拿到 null 应提示失败）。
                todos.remove(id);
                nextId = beforeNext;
                return null;
            }
            return id;
        }
    }

    /**
     * 删除一条待办。
     *
     * @param id 待办 id
     * @return 是否删除成功
     */
    public boolean remove(String id) {
        synchronized (lock) {
            if (!todos.containsKey(id)) {
                return false;
            }
            Map<String, Todo> before = new LinkedHashMap<>(todos);
            todos.remove(id);
            if (!save()) {
                todos.clear();
                todos.putAll(before);
                return false;
            }
            return true;
        }
    }

    /**
     * 标记完成 / 取消完成。
     *
     * @param id   待办 id
     * @param done 是否完成
     * @return 是否修改成功
     */
    public boolean setDone(String id, boolean done) {
        synchronized (lock) {
            Todo t = todos.get(id);
            if (t == null) {
                return false;
            }
            boolean before = t.done;
            t.done = done;
            if (!save()) {
                t.done = before;
                return false;
            }
            return true;
        }
    }

    /** 按 id 取待办。 */
    public Todo get(String id) {
        synchronized (lock) {
            return todos.get(id);
        }
    }

    /** 全部待办（按 id 序）。 */
    public List<Todo> list() {
        synchronized (lock) {
            List<Todo> out = new ArrayList<>();
            List<String> keys = new ArrayList<>(todos.keySet());
            keys.sort((a, b) -> {
                try {
                    return Integer.compare(Integer.parseInt(a), Integer.parseInt(b));
                } catch (NumberFormatException e) {
                    return a.compareTo(b);
                }
            });
            for (String k : keys) {
                out.add(todos.get(k));
            }
            return out;
        }
    }

    /** 未完成数量。 */
    public int pendingCount() {
        synchronized (lock) {
            int n = 0;
            for (Todo t : todos.values()) {
                if (!t.done) {
                    n++;
                }
            }
            return n;
        }
    }

    /** 全部 id（保持插入序）。 */
    public List<String> ids() {
        synchronized (lock) {
            return new ArrayList<>(todos.keySet());
        }
    }

    /** id → 待办（保持插入序，供列表展示用）。 */
    public Map<String, Todo> entrySet() {
        synchronized (lock) {
            return new LinkedHashMap<>(todos);
        }
    }
}
