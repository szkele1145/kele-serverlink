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
        if (!lastLoadSucceeded()) {
            // 文件损坏：保留内存里已有数据，不被空表冲掉。
            LOGGER.warn("[关键词] 加载失败，保留内存中的 {} 个", keyWords.size());
            return;
        }
        synchronized (lock) {
            // 先建临时表：单条坏数据只跳过该条，不毁全部。
            Map<String, String> loaded = new LinkedHashMap<>();
            int skipped = 0;
            for (Map.Entry<String, Object> e : data.entrySet()) {
                String value = e.getValue() instanceof JsonElement
                        ? fromJsonString((JsonElement) e.getValue()) : null;
                if (e.getKey() == null || e.getKey().isEmpty() || value == null) {
                    skipped++;
                    continue;
                }
                loaded.put(e.getKey(), value);
            }
            keyWords.clear();
            keyWords.putAll(loaded);
            LOGGER.info("[关键词] 已加载 {} 个{}", keyWords.size(),
                    skipped > 0 ? "（跳过 " + skipped + " 条坏数据）" : "");
        }
    }

    @Override
    public boolean save() {
        synchronized (lock) {
            data.clear();
            data.putAll(keyWords);
            return super.save();
        }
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

    /** 添加关键词。保存失败时回滚并返回 false（不报假成功）。 */
    public boolean add(String word, String reply) {
        if (word == null || word.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            Map<String, String> before = new LinkedHashMap<>(keyWords);
            keyWords.put(word, reply == null ? "" : reply);
            if (!save()) {
                keyWords.clear();
                keyWords.putAll(before);
                return false;
            }
            return true;
        }
    }

    /** 删除关键词。保存失败时回滚并返回 false。 */
    public boolean remove(String word) {
        synchronized (lock) {
            if (!keyWords.containsKey(word)) {
                return false;
            }
            Map<String, String> before = new LinkedHashMap<>(keyWords);
            keyWords.remove(word);
            if (!save()) {
                keyWords.clear();
                keyWords.putAll(before);
                return false;
            }
            return true;
        }
    }

    /** 全部关键词。 */
    public Map<String, String> all() {
        synchronized (lock) {
            return new LinkedHashMap<>(keyWords);
        }
    }
}
