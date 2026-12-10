package com.kele.serverlink.util;

import com.kele.serverlink.util.Lang;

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

    /**
     * 线程级上下文语言（处理某条 QQ 消息期间生效）。
     *
     * <p>群内 {@code #语言 en_us} 只改**该群**的语言。如果每个文案都要
     * 手动传 langOf(groupId)，很容易漏（实测就有 #状态 还是中文）。
     * 这里在处理群消息时把语言放进 ThreadLocal，所有 {@link #t(String, Object...)}
     * 自动跟随 —— 漏不掉。
     *
     * <p><b>必须声明在静态块之前</b>：静态块里的 load() 会调 t() →
     * current() → CONTEXT.get()，顺序反了就是 NPE（真机踩过：启动即崩）。
     */
    private static final ThreadLocal<String> CONTEXT = new ThreadLocal<>();

    /** 当前全局语言（游戏内 /kele language 改的就是它）。 */
    private static volatile String current = "zh_cn";

    static {
        load("/keleserverlink/lang/zh_cn.json", "zh_cn");
        load("/keleserverlink/lang/en_us.json", "en_us");
    }

    /** 设置当前线程的语言上下文（null = 清除）。 */
    public static void setContextLanguage(String lang) {
        if (lang == null || lang.isEmpty()) {
            CONTEXT.remove();
        } else {
            CONTEXT.set(lang);
        }
    }

    /** 清除语言上下文。 */
    public static void clearContextLanguage() {
        CONTEXT.remove();
    }

    /** 读取当前线程的原始语言上下文（未设置返回 null，不含全局兜底）。 */
    public static String peekContextLanguage() {
        return CONTEXT.get();
    }

    private Lang() {
    }

    private static void load(String resource, String lang) {
        try (InputStream in = Lang.class.getResourceAsStream(resource)) {
            if (in == null) {
                LOGGER.warn(resource, resource);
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

    /** 当前语言：线程上下文优先，其次全局。 */
    public static String current() {
        String ctx = CONTEXT.get();
        if (ctx != null && !ctx.isEmpty()) {
            return ctx;
        }
        return current;
    }

    /** 已加载的语言列表。 */
    public static java.util.List<String> available() {
        return new java.util.ArrayList<>(BUILTIN.keySet());
    }

    /**
     * 全局默认语言的持久化回调（由 CommandSystem 接到 config.yml 上）。
     *
     * <p>存 {@code Kele.language}。用 config.yml 而不是独立文件：v1.0.2 起
     * 有配置迁移机制，值会被保留、注释自动更新到新版说明。
     */
    private static volatile Runnable persistHook;

    /** 设置持久化回调（保存全局语言）。 */
    public static void setPersistHook(Runnable hook) {
        persistHook = hook;
        if (hook != null) {
            loadPersisted();
        }
    }

    /** 读取保存过的全局语言（由回调提供）。 */
    private static void loadPersisted() {
        try {
            String saved = persistGetter == null ? null : persistGetter.get();
            if (saved != null && !saved.isEmpty() && BUILTIN.containsKey(saved)) {
                current = saved;
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取全局语言失败（已忽略）：{}", e.toString());
        }
    }

    /** 读取保存过的全局语言的取值器。 */
    private static volatile java.util.function.Supplier<String> persistGetter;

    /** 设置读取全局语言的取值器。 */
    public static void setPersistGetter(java.util.function.Supplier<String> getter) {
        persistGetter = getter;
    }

    /** 保存全局语言。 */
    private static void savePersisted() {
        try {
            if (persistHook != null) {
                persistHook.run();
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存全局语言失败：{}", e.toString());
        }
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
            return t("cmd.lang.available", String.join(", ", available()));
        }
        if (!BUILTIN.containsKey(code)) {
            return t("cmd.lang.unsupported", lang, String.join(", ", available()));
        }
        current = code;
        savePersisted();
        return t("cmd.lang.switched", code);
    }

    /**
     * 取文本。
     *
     * @param key  文本键
     * @param args 格式化参数（{} 占位）
     */
    public static String t(String key, Object... args) {
        return tl(current(), key, args);
    }

    /**
     * 按指定语言取文本。
     *
     * <p><b>方法名是 {@code tl} 而不是 {@code t}</b>：{@code t(String, Object...)}
     * 与 {@code t(String, String, Object...)} 存在重载歧义 ——
     * {@code t("en_us", "some.key")} 会被解析成「key=en_us, args=["some.key"]」，
     * 返回 "en_us" 而不是查表（真机踩过：#语言 直接回显语言代码）。
     *
     * <p>回退链：指定语言 → 中文 → key 本身。
     */
    public static String tl(String lang, String key, Object... args) {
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
            // **必须用 MessageFormat 而不是 String.format**：
            // 语言包里的占位符是 {0} / {1}（MessageFormat 语法），
            // String.format 只认 %s —— 实测 String.format("x: {0}", "y")
            // 原样返回 "x: {0}"，占位符永远不替换。
            // 单引号在 MessageFormat 里是转义符：文案 "kele's ServerLink v{0}"
            // 的未配对 ' 会把 {0} 一起 quote 掉（显示成 keles ... v{0}）。
            // 这里把单引号 doubled 转义，保证占位符正常替换、撇号正常显示。
            String safe = v.replace("'", "''");
            return java.text.MessageFormat.format(safe, args);
        } catch (Exception e) {
            // 参数个数不匹配等 → 原样返回，避免抛异常打断命令
            LOGGER.warn("[语言] 格式化失败 key={} err={}", key, e.toString());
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
