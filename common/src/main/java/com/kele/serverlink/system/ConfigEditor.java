package com.kele.serverlink.system;

import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.util.KeleFileLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 群内/私聊改配置（v1.0.4）。
 *
 * <p><b>为什么需要</b>：服主改配置的传统路径是「SSH 上服务器 → 改
 * config.yml → 进游戏 /kele 重载配置」。面板服主往往连不上 SSH，只能
 * 开 MC 控制台，但控制台输入中文配置项很痛苦。直接在群里发
 * {@code #改配置 connector.Telegram.enable true} 就能改完并热重载。
 *
 * <p><b>安全边界</b>（必须严格 —— 群里可能不止服主一个人）：
 * <ul>
 *   <li>只允许管理员操作（{@code isAdmin} 由调用方判定）；</li>
 *   <li>私聊时：必须是「该平台私聊即管理员」或本身在 admin_ids 里；</li>
 *   <li>会话必须在 {@code permissions.config_chat_ids} 白名单里
 *       （留空 = 只允许私聊改，这是用户明确要求的默认）；</li>
 *   <li><b>路径白名单</b>：只允许改指定前缀下的配置
 *       （{@link #ALLOWED_PREFIXES}），像 bot token、下载镜像这种
 *       敏感项不允许从群里改 —— 避免 token 泄露到群消息里。</li>
 *   <li>值长度上限，防止往 config.yml 里灌垃圾。</li>
 * </ul>
 */
public final class ConfigEditor {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/ConfigEdit");

    /** 允许从群里修改的配置路径前缀（其余一律拒绝）。 */
    private static final List<String> ALLOWED_PREFIXES = Arrays.asList(
            "Kele.",
            "connector.minecraft.",
            "connector.QQ.permissions.",
            "connector.Telegram.permissions.",
            "connector.Discord.permissions.",
            "system.ban_words.",
            "system.bound.",
            "system.key_words.",
            "system.todo.",
            "system.announce.",
            "system.lag_alert.",
            "system.vote.",
            "mcdr.");

    /** 值最大长度。 */
    private static final int MAX_VALUE_LENGTH = 500;

    private final YamlConfig config;
    /** 热重载回调（改完立刻生效）。 */
    private final Runnable reloadRunnable;

    public ConfigEditor(YamlConfig config, Runnable reloadRunnable) {
        this.config = config;
        this.reloadRunnable = reloadRunnable;
    }

    /** 结果码。 */
    public enum Result {
        /** 成功。 */
        OK,
        /** 路径不允许。 */
        PATH_DENIED,
        /** 路径不存在。 */
        PATH_NOT_FOUND,
        /** 值非法。 */
        VALUE_INVALID,
        /** 写入失败。 */
        SAVE_FAILED
    }

    /**
     * 改一个配置项并热重载。
     *
     * @param path 配置路径（如 {@code connector.Telegram.enable}）
     * @param rawValue 值（字符串）
     * @return 结果码
     */
    public synchronized Result apply(String path, String rawValue) {
        String p = path == null ? "" : path.trim();
        // 空段（含尾点、连续点、首点）会让点路径落到空键上，历史上可把
        // 整段 Map 替换成标量；段内空白/控制字符同样不是合法路径。
        if (p.isEmpty() || p.startsWith(".") || p.endsWith(".") || p.contains("..")) {
            return Result.PATH_DENIED;
        }
        for (String segment : p.split("\\.", -1)) {
            if (segment.isBlank() || segment.chars().anyMatch(
                    c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
                return Result.PATH_DENIED;
            }
        }
        if (!isPathAllowed(p)) {
            return Result.PATH_DENIED;
        }
        if (!config.contains(p)) {
            return Result.PATH_NOT_FOUND;
        }
        Object oldValue = lookupExact(p);
        // 只允许改叶子（标量/列表）；Map 节点整段替换会毁掉其下全部配置。
        if (oldValue instanceof java.util.Map) {
            return Result.PATH_DENIED;
        }
        String value = rawValue == null ? "" : rawValue.trim();
        if (value.length() > MAX_VALUE_LENGTH) {
            return Result.VALUE_INVALID;
        }
        Object parsed = parseValue(value, oldValue);
        if (parsed == INVALID) {
            return Result.VALUE_INVALID;
        }
        try {
            config.set(p, parsed);
            config.save();
        } catch (Exception e) {
            // 保存失败（含外部编辑冲突）时回滚内存值，避免内存与磁盘分叉后
            // 后续保存把未落盘的值连同外部编辑一起覆盖。
            try {
                config.set(p, oldValue);
            } catch (Exception ignored) {
            }
            LOGGER.warn("[改配置] 保存 {} 失败: {}", p, e.toString());
            return Result.SAVE_FAILED;
        }
        LOGGER.info("[改配置] {} = {}", p, value);
        if (reloadRunnable != null) {
            try {
                reloadRunnable.run();
            } catch (Exception e) {
                LOGGER.warn("[改配置] 热重载失败（配置已保存，重启后生效）: {}", e.toString());
            }
        }
        return Result.OK;
    }

    /** 路径是否允许修改。 */
    public static boolean isPathAllowed(String path) {
        // 注意：这里也用于「按前缀列举」，故允许尾点；apply() 另行拒绝尾点。
        if (path == null || path.isEmpty() || path.startsWith(".")
                || path.contains("..")) {
            return false;
        }
        for (String prefix : ALLOWED_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 允许修改的路径前缀列表（用于 #改配置 帮助文本）。 */
    public static List<String> allowedPrefixes() {
        return new ArrayList<>(new LinkedHashSet<>(ALLOWED_PREFIXES));
    }

    /**
     * 按原值的类型解析新值。
     *
     * <p>原值是布尔 → 解析 true/false；是整数 → 解析数字；否则按字符串。
     * 这样 {@code #改配置 connector.Telegram.enable true} 写进去的还是
     * 布尔值，不会变成字符串 "true"（YAML 里 "true" 加引号也是字符串，
     * 读出来 boolean 判断会失败）。
     */
    private static final Object INVALID = new Object();

    /** 按点路径取真实值（区分「值为 null」与「不存在」，后者已在 apply 拦截）。 */
    private Object lookupExact(String path) {
        Object cur = config.getRoot();
        for (String part : path.split("\\.", -1)) {
            if (!(cur instanceof java.util.Map)) {
                return null;
            }
            cur = ((java.util.Map<?, ?>) cur).get(part);
        }
        return cur;
    }

    private Object parseValue(String value, Object oldValue) {
        if (oldValue instanceof Boolean) {
            String v = value.toLowerCase(java.util.Locale.ROOT);
            if (v.equals("true") || v.equals("yes") || v.equals("on") || v.equals("1")) {
                return Boolean.TRUE;
            }
            if (v.equals("false") || v.equals("no") || v.equals("off") || v.equals("0")) {
                return Boolean.FALSE;
            }
            return INVALID;
        }
        if (oldValue instanceof Integer) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return INVALID;
            }
        }
        if (oldValue instanceof Long) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException e) {
                return INVALID;
            }
        }
        if (oldValue instanceof Double) {
            try {
                double d = Double.parseDouble(value);
                return Double.isFinite(d) ? d : INVALID;
            } catch (NumberFormatException e) {
                return INVALID;
            }
        }
        if (oldValue instanceof List) {
            // 列表：逗号分隔
            List<String> out = new ArrayList<>();
            for (String part : value.split(",")) {
                String t = part.trim();
                if (!t.isEmpty()) {
                    out.add(t);
                }
            }
            return out;
        }
        return value;
    }

    /**
     * 列出当前可改的配置项（按前缀分组）。
     *
     * <p>给 {@code #改配置} 无参数时用 —— 用户能看到有哪些能改。
     */
    public List<String> listEditable(String prefix) {
        List<String> out = new ArrayList<>();
        String pre = prefix == null ? "" : prefix.trim();
        if (!pre.isEmpty() && !isPathAllowed(pre)) {
            return out;
        }
        try {
            collectLeaves(config.getRoot(), "", pre, out);
        } catch (Exception e) {
            LOGGER.warn("[改配置] 列举失败: {}", e.toString());
        }
        return out;
    }

    /** 递归收集叶子节点路径。 */
    private void collectLeaves(Object node, String path, String filter, List<String> out) {
        if (!(node instanceof java.util.Map)) {
            return;
        }
        for (var e : ((java.util.Map<?, ?>) node).entrySet()) {
            String key = String.valueOf(e.getKey());
            String full = path.isEmpty() ? key : path + "." + key;
            Object value = e.getValue();
            if (value instanceof java.util.Map) {
                collectLeaves(value, full, filter, out);
            } else {
                if (!filter.isEmpty() && !full.startsWith(filter)) {
                    continue;
                }
                if (isPathAllowed(full)) {
                    out.add(full);
                }
            }
        }
    }
}
