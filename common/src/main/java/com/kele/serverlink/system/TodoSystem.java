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
            Todo t = new Todo(
                    o.has("creator") && !o.get("creator").isJsonNull() ? o.get("creator").getAsString() : "",
                    o.has("text") && !o.get("text").isJsonNull() ? o.get("text").getAsString() : "");
            t.done = o.has("done") && !o.get("done").isJsonNull() && o.get("done").getAsBoolean();
            t.created = o.has("created") && !o.get("created").isJsonNull()
                    ? o.get("created").getAsLong() : 0L;
            return t;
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
        synchronized (lock) {
            todos.clear();
            JsonElement nextEl = (JsonElement) data.get("next_id");
            int loadedNext = 1;
            if (nextEl != null && !nextEl.isJsonNull()) {
                try {
                    // next_id 来自用户编辑的文件：可能填成字符串或非数字，
                    // 裸 int() 会抛异常 → 整个系统初始化失败。失败回退 1。
                    // fromJsonString 同时兼容早期包装格式 {"num":N}。
                    loadedNext = Integer.parseInt(fromJsonString(nextEl).trim());
                } catch (Exception e) {
                    LOGGER.warn("[待办] next_id 非法（{}），回退到 1", nextEl);
                    loadedNext = 1;
                }
            }
            JsonElement todosEl = (JsonElement) data.get("todos");
            int maxId = 0;
            if (todosEl != null && todosEl.isJsonObject()) {
                JsonObject obj = todosEl.getAsJsonObject();
                for (String key : obj.keySet()) {
                    JsonElement v = obj.get(key);
                    if (!v.isJsonObject()) {
                        continue;
                    }
                    todos.put(key, Todo.fromJson(v.getAsJsonObject()));
                    try {
                        maxId = Math.max(maxId, Integer.parseInt(key));
                    } catch (NumberFormatException ignored) {
                        // 非数字 key：跳过，不影响其它条目
                    }
                }
            }
            nextId = Math.max(loadedNext, maxId + 1);
            LOGGER.info("[待办] 已加载 {} 条待办，下一个 id={}", todos.size(), nextId);
        }
    }

    @Override
    public void save() {
        synchronized (lock) {
            data.clear();
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, Todo> e : todos.entrySet()) {
                obj.add(e.getKey(), e.getValue().toJson());
            }
            data.put("next_id", nextId);
            data.put("todos", obj);
        }
        super.save();
    }

    /**
     * 添加一条待办。
     *
     * @param creator 创建者
     * @param text    内容
     * @return 新待办的 id
     */
    public String add(String creator, String text) {
        String id;
        synchronized (lock) {
            id = String.valueOf(nextId++);
            todos.put(id, new Todo(creator, text));
        }
        save();
        return id;
    }

    /**
     * 删除一条待办。
     *
     * @param id 待办 id
     * @return 是否删除成功
     */
    public boolean remove(String id) {
        boolean removed;
        synchronized (lock) {
            removed = todos.remove(id) != null;
        }
        if (removed) {
            save();
        }
        return removed;
    }

    /**
     * 标记完成 / 取消完成。
     *
     * @param id   待办 id
     * @param done 是否完成
     * @return 是否修改成功
     */
    public boolean setDone(String id, boolean done) {
        boolean ok;
        synchronized (lock) {
            Todo t = todos.get(id);
            if (t == null) {
                ok = false;
            } else {
                t.done = done;
                ok = true;
            }
        }
        if (ok) {
            save();
        }
        return ok;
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
