package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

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
 * 违禁词系统。
 *
 * <p>命中违禁词的 QQ 消息<b>不会注入游戏</b>（在注入前拦截），并回复命中原因。
 *
 * <p><b>为什么是「不发」而不是「发了再撤回」</b>
 * <p>--------------------------------
 * 原版撤回协议 {@code ClientboundDeleteChatPacket} 携带的是
 * {@link net.minecraft.network.chat.MessageSignature} —— 那是**玩家聊天**
 * 的签名，系统消息（{@code ClientboundSystemChatPacket}）根本没有签名，
 * 因此**无法撤回**。旧 MCDR 插件用 mod 注入 PlayerChat 包才能撤回，
 * 那正是我们要摆脱的方案。
 *
 * <p>所以这里的策略是「先检查、后注入」：命中就不发。代价是玩家看不到
 * 那条消息被撤回的过程，但好处是不依赖任何客户端 mod，且不存在「撤回失败
 * 留下脏字」的情况。
 *
 * <p>数据格式（与旧 MCDR 插件的 ban_words.json 一致，便于迁移）：
 * <pre>
 * { "脏话": "理由" }
 * </pre>
 */
public final class BanWordSystem extends JsonStore {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/BanWord");

    /** 命中的违禁词 → 理由。 */
    private final Map<String, String> banWords = new LinkedHashMap<>();

    public BanWordSystem(Path file) {
        super(file);
    }

    @Override
    public void load() {
        super.load();
        if (!lastLoadSucceeded()) {
            // 文件损坏：保留内存里已有数据，不被空表冲掉。
            LOGGER.warn("[违禁词] 加载失败，保留内存中的 {} 个", banWords.size());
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
            banWords.clear();
            banWords.putAll(loaded);
            LOGGER.info("[违禁词] 已加载 {} 个{}", banWords.size(),
                    skipped > 0 ? "（跳过 " + skipped + " 条坏数据）" : "");
        }
    }

    @Override
    public boolean save() {
        synchronized (lock) {
            data.clear();
            data.putAll(banWords);
            return super.save();
        }
    }

    /**
     * 检查消息是否含违禁词。
     *
     * @param text 消息正文
     * @return 命中的违禁词与理由；未命中返回 {@code null}
     */
    public String[] check(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        synchronized (lock) {
            for (Map.Entry<String, String> e : banWords.entrySet()) {
                String word = e.getKey();
                if (word != null && !word.isEmpty() && text.contains(word)) {
                    return new String[]{word, e.getValue() == null ? "" : e.getValue()};
                }
            }
        }
        return null;
    }

    /**
     * 处理一条消息：命中则拦截。
     *
     * @param text 消息正文
     * @return 提示文本（未命中返回 {@code null}，表示可以正常注入）
     */
    public String handle(String text) {
        String[] hit = check(text);
        if (hit == null) {
            return null;
        }
        String word = hit[0];
        String reason = hit[1];
        StringBuilder sb = new StringBuilder();
        sb.append(Lang.t("k.5ed08b74aa")).append(word).append("」");
        if (!reason.isEmpty()) {
            sb.append(Lang.t("k.a6a3112f5e")).append(reason);
        }
        sb.append(Lang.t("k.ba24099b67"));
        return sb.toString();
    }

    /** 添加违禁词。保存失败时回滚并返回 false（不报假成功）。 */
    public boolean add(String word, String reason) {
        if (word == null || word.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            Map<String, String> before = new LinkedHashMap<>(banWords);
            banWords.put(word, reason == null ? "" : reason);
            if (!save()) {
                banWords.clear();
                banWords.putAll(before);
                return false;
            }
            return true;
        }
    }

    /** 删除违禁词。保存失败时回滚并返回 false。 */
    public boolean remove(String word) {
        synchronized (lock) {
            if (!banWords.containsKey(word)) {
                return false;
            }
            Map<String, String> before = new LinkedHashMap<>(banWords);
            banWords.remove(word);
            if (!save()) {
                banWords.clear();
                banWords.putAll(before);
                return false;
            }
            return true;
        }
    }

    /** 全部违禁词（词 → 理由）。 */
    public Map<String, String> all() {
        synchronized (lock) {
            return new LinkedHashMap<>(banWords);
        }
    }
}
