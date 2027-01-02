package com.kele.serverlink.system;

import com.kele.serverlink.config.ConfigDiff;
import com.kele.serverlink.config.MiniYaml;
import com.kele.serverlink.config.YamlConfig;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Template determines types even when a user quoted a boolean or a number. */
final class MenuConfig {
    static final int LIMIT = 50;
    private static final YamlConfig DEFAULTS = new YamlConfig(null);
    private static final Map<String, String> HELP = new java.util.HashMap<>();
    static {
        String template = YamlConfig.defaultConfigYaml();
        DEFAULTS.replaceRoot(MiniYaml.parse(template));
        // Only use shipped comments. A user's private notes must never reach an item tooltip.
        List<String> keys = new ArrayList<>();
        for (String line : template.split("\n")) {
            String body = line.stripLeading();
            int colon = body.indexOf(':');
            if (colon < 1 || body.startsWith("#") || body.startsWith("-")) continue;
            int depth = (line.length() - body.length()) / 2;
            if (depth > keys.size()) continue;
            keys.subList(depth, keys.size()).clear();
            keys.add(body.substring(0, colon));
            String help = ConfigDiff.splitComment(body.substring(colon + 1))[1];
            if (help != null) HELP.put(String.join(".", keys), help.substring(1).trim());
        }
    }

    private static final Set<String> PRIVATE = Set.of("token", "secret", "appid", "proxy",
            "admin_ids", "admin_group_ids", "config_chat_ids", "friend_is_admin", "staff_session",
            "shared_dir", "discord_role", "discord_guild", "host", "path", "player_name_pattern");
    private static final Map<String, List<String>> CHOICES = Map.of(
            "connector.QQ.connection.type", List.of("onebot", "ws"),
            "connector.QQ.connection.onebot.mode", List.of("embedded", "external"),
            "system.online_report.theme", List.of("light", "dark"));


    // 菜单里给用户看的大白话名称，不暴露内部配置键名。
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("connector", "聊天平台连接"), Map.entry("system", "系统功能"),
            Map.entry("mcdr", "MCDR 命令转发"), Map.entry("QQ", "QQ"), Map.entry("Telegram", "Telegram"),
            Map.entry("Discord", "Discord"), Map.entry("minecraft", "游戏内设置"),
            Map.entry("connection", "连接设置"), Map.entry("onebot", "OneBot 设置"),
            Map.entry("official", "QQ 官方机器人"), Map.entry("permissions", "权限设置"),
            Map.entry("community", "工单与反馈"), Map.entry("staff_session", "管理群（不填也能用工单）"),
            Map.entry("approval", "入服申请审核"), Map.entry("shared_dir", "多服共享目录"),
            Map.entry("server_id", "本服代号"), Map.entry("discord_guild", "Discord 服务器"),
            Map.entry("discord_role", "Discord 身份组"), Map.entry("weekly_time", "周报发送时间"),
            Map.entry("online_report", "在线统计图"), Map.entry("bound", "账号绑定"),
            Map.entry("bound_notice", "未绑定提醒"), Map.entry("config_check", "配置检验"),
            Map.entry("update", "更新检查"), Map.entry("startup_command", "启动指令"),
            Map.entry("self_test", "启动自检"), Map.entry("lag_alert", "卡顿告警"),
            Map.entry("vote", "投票"), Map.entry("enable", "开启"), Map.entry("type", "接入方式"),
            Map.entry("mode", "运行模式"), Map.entry("host", "服务器地址"), Map.entry("port", "端口"),
            Map.entry("path", "路径"), Map.entry("token", "密钥（保密）"), Map.entry("secret", "密钥（保密）"),
            Map.entry("appid", "应用编号（保密）"), Map.entry("proxy", "代理（保密）"),
            Map.entry("admin_ids", "管理员名单"), Map.entry("admin_group_ids", "管理群名单"),
            Map.entry("config_chat_ids", "可改配置的群"), Map.entry("friend_is_admin", "私聊算管理员"),
            Map.entry("group_ids", "监听的群"), Map.entry("command_prefix", "命令前缀"),
            Map.entry("player_name_pattern", "玩家名格式"), Map.entry("reconnect", "断线重连间隔（秒）"),
            Map.entry("poll_timeout", "消息等待时间（秒）"), Map.entry("theme", "图片主题"),
            Map.entry("name", "显示名称"), Map.entry("daily_time", "日报发送时间"),
            Map.entry("daily_groups", "日报发到哪些群"), Map.entry("filter_bots", "过滤机器人消息"),
            Map.entry("max_java_bound", "每人最多绑几个 Java 版账号"),
            Map.entry("max_bedrock_bound", "每人最多绑几个基岩版账号"),
            Map.entry("tps_threshold", "卡顿判定 TPS"), Map.entry("tick_ms_threshold", "卡顿判定毫秒"),
            Map.entry("sustain_seconds", "持续多久才告警（秒）"), Map.entry("cooldown_seconds", "告警冷却（秒）"),
            Map.entry("timeout", "超时时间（秒）"), Map.entry("player_notice_cooldown", "玩家提醒冷却（秒）"));

    enum Kind { FOLDER, SWITCH, CHOICE, INPUT, LIST, LOCKED }
    record Node(String path, Kind kind, Object value, Object next, String color) {
        String help() { return HELP.getOrDefault(path, ""); }
        String key() { return path.substring(path.lastIndexOf('.') + 1); }
        /** 给用户看的大白话名称：优先中文名，其次配置注释首句，最后才用键名。 */
        String label() {
            String named = LABELS.get(key());
            if (named != null) return named;
            String h = help();
            if (!h.isBlank()) {
                String first = h.split("[，。；;]")[0].trim();
                if (!first.isBlank() && first.length() <= 24) return first;
            }
            return key();
        }
    }
    private final YamlConfig config;

    MenuConfig(YamlConfig config) { this.config = config; }

    List<Node> children(String prefix) {
        Map<String, Object> current = prefix.isEmpty() ? config.getRoot() : config.getMap(prefix);
        List<Node> nodes = new ArrayList<>();
        for (String key : new ArrayList<>(current.keySet())) {
            if (key.contains(".")) continue;
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            if (DEFAULTS.contains(path)) nodes.add(node(path));
        }
        return nodes;
    }

    Node node(String path) {
        Object schema = DEFAULTS.getRaw(path, null);
        Object value = config.getRaw(path, null);
        Node locked = new Node(path, Kind.LOCKED, null, null, null);
        if (schema == null || value == null || PRIVATE.contains(locked.key())
                || path.matches("system\\.(update|startup_command)(\\..*)?")) return locked;
        if (schema instanceof Map<?,?> map)
            return !map.isEmpty() && value instanceof Map ? new Node(path, Kind.FOLDER, null, null, null) : locked;
        if (schema instanceof List<?> list) {
            if (!(value instanceof List<?> actual) || !simple(list) || !simple(actual)) return locked;
            return new Node(path, Kind.LIST, List.copyOf(actual), null, null);
        }
        if (value instanceof Map || value instanceof List) return locked;
        if (schema instanceof Boolean defaultValue) {
            boolean active = config.getBoolean(path, defaultValue);
            return new Node(path, Kind.SWITCH, value, !active, active ? "lime_concrete" : "red_concrete");
        }
        List<String> options = CHOICES.get(path);
        if (options != null) {
            String key = value.toString().trim().toLowerCase(Locale.ROOT);
            int i = options.indexOf(switch (key) {
                case "official" -> "ws";
                case "ob11", "onebot11" -> "onebot";
                case "builtin", "built-in" -> "embedded";
                default -> key;
            });
            return new Node(path, Kind.CHOICE, value, options.get((i + 1) % options.size()),
                    i == 0 ? "yellow_concrete" : i == 1 ? "blue_concrete" : "gray_concrete");
        }
        return validText(value.toString()) ? new Node(path, Kind.INPUT, value, null, null) : locked;
    }

    private static boolean simple(List<?> list) {
        return list.stream().allMatch(v -> v instanceof String || v instanceof Number || v instanceof Boolean);
    }

    static boolean validText(String text) { return validText(text, LIMIT); }

    static boolean validText(String text, int limit) {
        return text != null && text.length() <= limit && text.chars().noneMatch(c -> c == '§' || Character.isISOControl(c));
    }

    /** index -1 edits a scalar or appends a list entry. Empty input removes a selected list entry. */
    boolean save(Node shown, String input, int index) throws IOException {
        if (!shown.equals(node(shown.path()))) return false;
        Object next = switch (shown.kind()) {
            case SWITCH, CHOICE -> shown.next();
            case INPUT -> parse(shown.path(), input);
            case LIST -> {
                if (!validText(input)) throw new IllegalArgumentException("输入超长或包含无效字符");
                List<Object> list = new ArrayList<>((List<?>) shown.value());
                String text = input.trim();
                if (index == -1) {
                    if (text.isBlank()) throw new IllegalArgumentException("新增内容不能为空");
                    list.add(parseElement(shown.path(), list, text));
                } else if (text.isBlank()) list.remove(index);
                else list.set(index, parseElement(list.get(index), text));
                yield list;
            }
            default -> throw new IllegalArgumentException("该项仅可在配置文件中修改");
        };
        return config.editExisting(shown.path(), shown.value(), next);
    }

    /** Keep the element type: editing a numeric/boolean list must not turn entries into strings. */
    private Object parseElement(String path, List<Object> current, String text) {
        Object sample = !current.isEmpty() ? current.get(0) : null;
        if (sample == null && DEFAULTS.getRaw(path, null) instanceof List<?> schema && !schema.isEmpty())
            sample = schema.get(0);
        return parseElement(sample, text);
    }

    private Object parseElement(Object sample, String text) {
        try {
            if (sample instanceof Boolean) {
                if (!text.equalsIgnoreCase("true") && !text.equalsIgnoreCase("false"))
                    throw new IllegalArgumentException("该项是布尔值，请输入 true 或 false");
                return Boolean.parseBoolean(text);
            }
            if (sample instanceof Double || sample instanceof Float) {
                double d = Double.parseDouble(text);
                if (!Double.isFinite(d)) throw new NumberFormatException();
                if (sample instanceof Float) return (float) d;
                return d;
            }
            if (sample instanceof Number) {
                long n = Long.parseLong(text);
                if (sample instanceof Integer && n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE)
                    return (int) n;
                return n;
            }
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("该项是数字，请输入有效数字");
        }
        return text;
    }

    private Object parse(String path, String text) {
        if (!validText(text)) throw new IllegalArgumentException("输入超长或包含无效字符");
        Object schema = DEFAULTS.getRaw(path, null);
        String s = text.trim();
        if (schema instanceof Number) {
            if (schema instanceof Double) {
                if (!s.matches("\\d*\\.?\\d+")) throw new IllegalArgumentException("请输入非负小数");
                double d = Double.parseDouble(s);
                if (!Double.isFinite(d) || d > Integer.MAX_VALUE) throw new IllegalArgumentException("数值超出范围");
                if (path.endsWith(".required_percentage") && (d <= 0 || d > 1))
                    throw new IllegalArgumentException("通过比例须大于 0 且不超过 1");
                String base = "connector.QQ.connection.official.send_throttle_";
                if ((path.equals(base+"min") && d > config.getDouble(base+"max", 1.5))
                        || (path.equals(base+"max") && d < config.getDouble(base+"min", 0.5)))
                    throw new IllegalArgumentException("发送间隔下限不能大于上限");
                return d;
            }
            long n;
            try { n = Integer.parseInt(s); }
            catch (NumberFormatException ex) { throw new IllegalArgumentException("请输入有效整数"); }
            // Per-path ranges; 0 is meaningful for several items (off / unlimited / consumer default).
            int[] range = switch (path) {
                case "connector.QQ.connection.port" -> new int[]{1, 65535};
                case "connector.QQ.connection.reconnect" -> new int[]{0, 3600};
                case "connector.Telegram.poll_timeout" -> new int[]{0, 50};
                case "connector.minecraft.player_notice_cooldown" -> new int[]{0, 86400};
                case "system.bound.max_java_bound", "system.bound.max_bedrock_bound" -> new int[]{0, 100};
                case "system.lag_alert.tps_threshold" -> new int[]{0, 20};
                case "system.lag_alert.tick_ms_threshold" -> new int[]{1, 10000};
                case "system.lag_alert.sustain_seconds" -> new int[]{0, 3600};
                case "system.lag_alert.cooldown_seconds" -> new int[]{0, 86400};
                case "system.vote.shutdown.timeout" -> new int[]{10, 86400};
                default -> new int[]{0, 1000000};
            };
            int min = range[0], max = range[1];
            if (n < min || n > max) throw new IllegalArgumentException("请输入 " + min + " 至 " + max + " 之间的整数");
            return n;
        }
        if (path.endsWith("_time") && !s.isEmpty() && !s.matches("([01]\\d|2[0-3]):[0-5]\\d"))
            throw new IllegalArgumentException("时间格式为 HH:mm，清空可关闭定时发送");
        if (path.equals("Kele.command_prefix") && s.isEmpty()) throw new IllegalArgumentException("命令前缀不能为空");
        if (path.equals("system.community.server_id") && !s.isEmpty() && !s.matches("[a-zA-Z0-9_-]{1,32}"))
            throw new IllegalArgumentException("服务器 ID 只允许 1–32 位字母、数字、下划线或短横线");
        return s;
    }
}
