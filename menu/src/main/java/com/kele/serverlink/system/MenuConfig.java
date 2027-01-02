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

    enum Kind { FOLDER, SWITCH, CHOICE, INPUT, LIST, LOCKED }
    record Node(String path, Kind kind, Object value, Object next, String color) {
        String help() { return HELP.getOrDefault(path, ""); }
        String key() { return path.substring(path.lastIndexOf('.') + 1); }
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

    static boolean validText(String text) {
        return text != null && text.length() <= LIMIT && text.chars().noneMatch(c -> c == '§' || Character.isISOControl(c));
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
                    list.add(text);
                } else if (text.isBlank()) list.remove(index);
                else list.set(index, text);
                yield list;
            }
            default -> throw new IllegalArgumentException("该项仅可在配置文件中修改");
        };
        return config.editExisting(shown.path(), shown.value(), next);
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
            int min = path.endsWith("_cooldown") || path.endsWith(".cooldown_seconds") ? 0 : 1;
            int max = switch (path) {
                case "connector.QQ.connection.port" -> 65535;
                case "connector.Telegram.poll_timeout" -> 50;
                case "system.lag_alert.tps_threshold" -> 20;
                default -> Integer.MAX_VALUE;
            };
            if (n < min || n > max) throw new IllegalArgumentException("请输入 " + min + " 至 " + max + " 之间的整数");
            return n;
        }
        if (path.endsWith("_time") && !s.isEmpty() && !s.matches("([01]\\d|2[0-3]):[0-5]\\d"))
            throw new IllegalArgumentException("时间格式为 HH:mm，清空可关闭定时发送");
        if (path.equals("Kele.command_prefix") && s.isEmpty()) throw new IllegalArgumentException("命令前缀不能为空");
        if (path.equals("system.community.server_id") && !s.isEmpty() && !s.matches("[a-zA-Z0-9_-]{1,32}"))
            throw new IllegalArgumentException("服务器 ID 只允许 1–32 位字母、数字、下划线或短横线");
        return text;
    }
}
