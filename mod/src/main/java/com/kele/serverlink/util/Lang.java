package com.kele.serverlink.util;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 多语言文本。
 *
 * <p><b>设计</b>：
 * <ul>
 *   <li>语言包放在 jar 内：{@code /keleserverlink/lang/<lang>.json}</li>
 *   <li>内置 {@code zh_cn}（默认）与 {@code en_us}（英语）</li>
 *   <li>缺 key 时回退到中文，再回退到 key 本身（不会显示成 null）</li>
 * </ul>
 *
 * <p>语言由 QQ 群消息触发 {@code #语言 en_us} 切换（内存态，按群保存），
 * 游戏内命令 {@code /kele language en_us} 切换全局默认语言。
 */
public final class Lang {

    private static final KeleFileLog LOGGER = KeleFileLog.get("Lang");
    private static final Gson GSON = new Gson();

    /** 内置语言包：lang → (key → 文本)。 */
    private static final Map<String, Map<String, String>> BUILTIN = new LinkedHashMap<>();

    static {
        load("/keleserverlink/lang/zh_cn.json", "zh_cn");
        load("/keleserverlink/lang/en_us.json", "en_us");
    }

    /** 当前全局语言（游戏内 /kele language 改的就是它）。 */
    private static volatile String current = "zh_cn";

    private Lang() {
    }

    private static void load(String resource, String lang) {
        try (InputStream in = Lang.class.getResourceAsStream(resource)) {
            if (in == null) {
                LOGGER.warn("[语言] 内置语言包缺失: {}", resource);
                return;
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonElement el = GSON.fromJson(text, JsonElement.class);
            if (el == null || !el.isJsonObject()) {
                return;
            }
            Map<String, String> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
                map.put(e.getKey(), e.getValue().getAsString());
            }
            BUILTIN.put(lang, map);
            LOGGER.info("[语言] 已加载语言包 {}（{} 条）", lang, map.size());
        } catch (Exception e) {
            LOGGER.warn("[语言] 加载语言包 {} 失败: {}", resource, e.toString());
        }
    }

    /** 当前全局语言。 */
    public static String current() {
        return current;
    }

    /** 已加载的语言列表。 */
    public static java.util.List<String> available() {
        return new java.util.ArrayList<>(BUILTIN.keySet());
    }

    /**
     * 切换全局语言。
     *
     * @param lang 语言代码（如 en_us / zh_cn）
     * @return 切换结果说明
     */
    public static String setLanguage(String lang) {
        String code = lang == null ? "" : lang.trim().toLowerCase().replace('-', '_');
        if (code.isEmpty()) {
            return "可用语言：" + String.join(", ", available());
        }
        if (!BUILTIN.containsKey(code)) {
            return "不支持的语言：" + lang + "（可用：" + String.join(", ", available()) + "）";
        }
        current = code;
        return "语言已切换为：" + code;
    }

    /**
     * 取文本。
     *
     * @param key  文本键
     * @param args 格式化参数（{} 占位）
     */
    public static String t(String key, Object... args) {
        return t(current, key, args);
    }

    /**
     * 按指定语言取文本。
     *
     * <p>回退链：指定语言 → 中文 → key 本身。
     */
    public static String t(String lang, String key, Object... args) {
        String v = null;
        Map<String, String> pack = BUILTIN.get(lang);
        if (pack != null) {
            v = pack.get(key);
        }
        if (v == null) {
            pack = BUILTIN.get("zh_cn");
            if (pack != null) {
                v = pack.get(key);
            }
        }
        if (v == null) {
            v = key;
        }
        if (args == null || args.length == 0) {
            return v;
        }
        try {
            return String.format(v, args);
        } catch (Exception e) {
            // 参数个数不匹配等 → 原样返回，避免抛异常打断命令
            return v;
        }
    }

    /**
     * 取文本并按行拆分（帮助文本用）。
     */
    public static String[] lines(String key, Object... args) {
        return t(key, args).split("\n", -1);
    }
}
