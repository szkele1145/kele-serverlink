package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 关键词自动回复系统。
 *
 * <p>QQ 消息命中关键词时，自动回复配置的文本（支持多行）。
 *
 * <p>数据格式（与旧 MCDR 插件的 key_words.json 一致，便于迁移）：
 * <pre>
 * { "关键词": "回复内容" }
 * </pre>
 */
public final class KeyWordSystem extends JsonStore {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/KeyWord");

    /** 关键词 → 回复内容。 */
    private final Map<String, String> keyWords = new LinkedHashMap<>();

    public KeyWordSystem(Path file) {
        super(file);
    }

    @Override
    public void load() {
        super.load();
        synchronized (lock) {
            keyWords.clear();
            for (Map.Entry<String, Object> e : data.entrySet()) {
                keyWords.put(e.getKey(), fromJsonString((JsonElement) e.getValue()));
            }
            LOGGER.info("[关键词] 已加载 {} 个", keyWords.size());
        }
    }

    @Override
    public void save() {
        synchronized (lock) {
            data.clear();
            data.putAll(keyWords);
        }
        super.save();
    }

    /**
     * 查找命中的关键词。
     *
     * @param text 消息正文
     * @return 命中的关键词与回复；未命中返回 {@code null}
     */
    public String[] match(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        synchronized (lock) {
            for (Map.Entry<String, String> e : keyWords.entrySet()) {
                String word = e.getKey();
                if (word != null && !word.isEmpty() && text.contains(word)) {
                    return new String[]{word, e.getValue() == null ? "" : e.getValue()};
                }
            }
        }
        return null;
    }

    /** 添加关键词。 */
    public void add(String word, String reply) {
        synchronized (lock) {
            keyWords.put(word, reply == null ? "" : reply);
        }
        save();
    }

    /** 删除关键词。 */
    public boolean remove(String word) {
        boolean removed;
        synchronized (lock) {
            removed = keyWords.remove(word) != null;
        }
        if (removed) {
            save();
        }
        return removed;
    }

    /** 全部关键词。 */
    public Map<String, String> all() {
        synchronized (lock) {
            return new LinkedHashMap<>(keyWords);
        }
    }
}
