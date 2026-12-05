package com.kele.serverlink.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 配置文件（YAML 子集）读写与访问。
 *
 * <p>设计要点
 * <p>----------
 * <ul>
 *   <li><b>点路径访问</b>：{@code get("connector.QQ.permissions.group_ids")}，
 *       缺中间层自动返回默认值，不抛异常（用户配置经常缺字段）。</li>
 *   <li><b>类型安全取值</b>：{@link #getString} / {@link #getInt} / {@link #getBoolean}
 *       遇到类型不符时回退默认值并记警告——绝不因为用户写错一个值就让
 *       整个 mod 起不来。</li>
 *   <li><b>原子写入</b>：先写临时文件再 {@code ATOMIC_MOVE} 替换，避免
 *       写到一半掉电把配置写坏。</li>
 *   <li><b>热重载</b>：{@link #reload()} 重新读盘，供 {@code #重载配置} 使用。</li>
 * </ul>
 */
public final class YamlConfig {

    private final Path file;
    private Map<String, Object> root = new LinkedHashMap<>();
    private long lastModified;

    public YamlConfig(Path file) {
        this.file = file;
    }

    public Path getFile() {
        return file;
    }

    // ------------------------------------------------------------------ //
    // 读写
    // ------------------------------------------------------------------ //

    /** 读盘。文件不存在时创建一份默认配置。 */
    public void load() throws IOException {
        if (file == null) {
            return;
        }
        if (!Files.exists(file)) {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, defaultConfigYaml(), StandardCharsets.UTF_8);
            root = MiniYaml.parse(defaultConfigYaml());
            lastModified = Files.getLastModifiedTime(file).toMillis();
            return;
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        lastModified = Files.getLastModifiedTime(file).toMillis();
    }

    /** 重新读盘（热重载）。 */
    public void reload() throws IOException {
        load();
    }

    /** 原子写盘。 */
    public synchronized void save() throws IOException {
        if (file == null) {
            return;
        }
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, MiniYaml.dump(root), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // 部分文件系统不支持原子移动，退化为普通替换
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        lastModified = Files.getLastModifiedTime(file).toMillis();
    }

    /** 配置是否在磁盘上被改动过（用于自动热重载轮询）。 */
    public boolean isStale() {
        if (file == null || !Files.exists(file)) {
            return false;
        }
        try {
            return Files.getLastModifiedTime(file).toMillis() != lastModified;
        } catch (IOException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ //
    // 点路径访问
    // ------------------------------------------------------------------ //

    /** 按点路径取原始对象（可能是 Map / List / 标量），不存在返回 defaultValue。 */
    public Object getRaw(String path, Object defaultValue) {
        String[] parts = path.split("\\.");
        Object cur = root;
        for (String part : parts) {
            if (cur instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) cur;
                if (!map.containsKey(part)) {
                    return defaultValue;
                }
                cur = map.get(part);
            } else {
                return defaultValue;
            }
        }
        return cur == null ? defaultValue : cur;
    }

    public boolean contains(String path) {
        String[] parts = path.split("\\.");
        Object cur = root;
        for (String part : parts) {
            if (cur instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) cur;
                if (!map.containsKey(part)) {
                    return false;
                }
                cur = map.get(part);
            } else {
                return false;
            }
        }
        return true;
    }

    /** 取字符串。列表会拼接为逗号分隔（便于宽松读取）。 */
    public String getString(String path, String defaultValue) {
        Object v = getRaw(path, null);
        if (v == null) {
            return defaultValue;
        }
        if (v instanceof List) {
            List<?> list = (List<?>) v;
            StringBuilder sb = new StringBuilder();
            for (Object o : list) {
                if (sb.length() > 0) {
                    sb.append(",");
                }
                sb.append(o);
            }
            return sb.toString();
        }
        return String.valueOf(v);
    }

    /** 取整数；非法值回退 defaultValue。 */
    public int getInt(String path, int defaultValue) {
        Object v = getRaw(path, null);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v instanceof String) {
            try {
                return Integer.parseInt(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /** 取长整数；非法值回退 defaultValue。 */
    public long getLong(String path, long defaultValue) {
        Object v = getRaw(path, null);
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /** 取浮点；非法值回退 defaultValue。 */
    public double getDouble(String path, double defaultValue) {
        Object v = getRaw(path, null);
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /** 取布尔。兼容 YAML 的 true/false 与常见字符串写法。 */
    public boolean getBoolean(String path, boolean defaultValue) {
        Object v = getRaw(path, null);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof Number) {
            return ((Number) v).intValue() != 0;
        }
        if (v instanceof String) {
            String s = ((String) v).trim().toLowerCase();
            if (s.equals("true") || s.equals("yes") || s.equals("on") || s.equals("1")) {
                return true;
            }
            if (s.equals("false") || s.equals("no") || s.equals("off") || s.equals("0")) {
                return false;
            }
        }
        return defaultValue;
    }

    /**
     * 取 ID 列表（群号 / 用户号这类）。
     *
     * <p>为什么不用「直接遍历」
     * <p>----------------------
     * 配置项期望是列表，但用户很容易写成**标量**：
     * <pre>{@code group_ids: 123456789}</pre>
     * 此时裸遍历会**逐字符遍历这个字符串**（"1"、"2"……），凭空造出一堆
     * 不存在的目标 —— 消息发到不存在的群、日志里一堆失败，却看不出是配置
     * 写错了。所以这里统一归一化：标量 → 单元素列表；字符串容器 → 不拆。
     */
    public List<String> getIdList(String path) {
        Object v = getRaw(path, null);
        List<String> out = new ArrayList<>();
        if (v == null) {
            return out;
        }
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
            return out;
        }
        if (v instanceof Number) {
            out.add(String.valueOf(v));
            return out;
        }
        if (v instanceof List) {
            for (Object o : (List<?>) v) {
                if (o == null || o instanceof Map || o instanceof List) {
                    // Map/List 形态的元素不是合法 ID（空占位解析残留），
                    // 跳过 —— String.valueOf 会把它们变成 "{}" / "[]"
                    continue;
                }
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    /** 取字符串列表（不过滤空值之外的形态）。 */
    public List<String> getStringList(String path) {
        Object v = getRaw(path, null);
        List<String> out = new ArrayList<>();
        if (v instanceof List) {
            for (Object o : (List<?>) v) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        } else if (v instanceof String) {
            String s = ((String) v).trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * 命令前缀（统一入口）。
     *
     * <p>配置段名 {@code Kele}。集中到一个方法里取，避免多处硬编码
     * 段名/默认值不一致（曾出现过模板写一个段名、代码读另一个段名，
     * 导致用户改了前缀不生效的缺陷）。
     */
    public String getCommandPrefix() {
        String prefix = getString("Kele.command_prefix", "");
        return prefix.isEmpty() ? "#" : prefix;
    }

    /** 取嵌套 Map（可能是空 Map）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getMap(String path) {
        Object v = getRaw(path, null);
        if (v instanceof Map) {
            return (Map<String, Object>) v;
        }
        return new LinkedHashMap<>();
    }

    // ------------------------------------------------------------------ //
    // 写入
    // ------------------------------------------------------------------ //

    /** 按点路径写值（自动建中间层）。 */
    @SuppressWarnings("unchecked")
    public void set(String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> cur = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new LinkedHashMap<String, Object>();
                cur.put(parts[i], next);
            }
            cur = (Map<String, Object>) next;
        }
        cur.put(parts[parts.length - 1], value);
    }

    /** 整体替换根映射。 */
    public void replaceRoot(Map<String, Object> newRoot) {
        this.root = newRoot == null ? new LinkedHashMap<>() : newRoot;
    }

    public Map<String, Object> getRoot() {
        return root;
    }

    // ------------------------------------------------------------------ //
    // 默认配置
    // ------------------------------------------------------------------ //

    /**
     * 默认配置文本。
     *
     * <p>段名 {@code Kele}（本模组自己的命名）。
     */
    public static String defaultConfigYaml() {
        return String.join("\n",
                "# kele's ServerLink —— QQ ↔ Minecraft 双向互通",
                "#",
                "# 本文件由 mod 自动生成；修改后可用游戏内 /kele 重载配置 热重载。",
                "",
                "Kele:",
                "  command_prefix: \"#\"   # 命令前缀",
                "  group_admin: false     # 群指令只允许管理员执行",
                "  show_message_in_console: false",
                "",
                "connector:",
                "  QQ:",
                "    source_name: \"QQ\"",
                "    enable: true",
                "    enable_receive: true",
                "    enable_send: true",
                "    connection:",
                "      type: onebot          # 连接方式：onebot（连 OneBot 服务端，推荐）| ws（QQ 官方开放平台直连）",
                "      # ---- onebot 模式参数（type=onebot 时生效）----",
                "      host: 127.0.0.1       # OneBot 服务端地址",
                "      port: 15630           # OneBot 服务端 WS 端口",
                "      path: \"/ws\"           # WS 路径（多数实现为 /ws）",
                "      use_ssl: false        # 是否使用 wss",
                "      token: \"\"             # 访问令牌（OneBot 服务端设了 token 就必须填一致）",
                "      reconnect: 5          # 断线重连初始间隔（秒，指数退避到 60）",
                "      # ---- ws 模式参数（type=ws 时生效）----",
                "      official:",
                "        appid: \"\"          # 机器人 AppID",
                "        secret: \"\"         # 机器人密钥",
                "        send_throttle_min: 0.5",
                "        send_throttle_max: 1.5",
                "        cache_attachments: true",
                "        intents:",
                "          group_at_messages: true",
                "          c2c_messages: false",
                "          direct_message: false",
                "          guild_messages: false",
                "          interaction: false",
                "    permissions:",
                "      admin_ids:",
                "        -",
                "      admin_group_ids:",
                "        -",
                "      group_ids:",
                "        -",
                "      forward_group_ids:",
                "        -",
                "      notice_forward_groups:",
                "        -",
                "      friend_is_admin: false",
                "      custom_group_name:",
                "",
                "    chat_templates:",
                "      - \"({display_name}) {sender}: \": 1",
                "      - \"[{display_name}] {sender}: \": 1",
                "      - \"{display_name} | {sender} 说：\": 1",
                "      - \"{display_name} 的 {sender} : \": 1",
                "",
                "    others:",
                "      recall_notice: true    # 群消息撤回时在游戏内提示",
                "      forward_other_bot: false",
                "      change_group_card: true",
                "",
                "  minecraft:",
                "    source_name: \"Minecraft\"",
                "    enable: true",
                "    enable_receive: true",
                "    enable_send: true",
                "",
                "    native_chat:",
                "      enable: true",
                "      show_group_prefix: true",
                "      prefix_color: \"\"",
                "",
                "    mc_achievement: true",
                "    mc_death: true",
                "    player_join_notice: true",
                "    player_left_notice: true",
                "    bot_join_notice: true",
                "    bot_left_notice: true",
                "    player_notice_cooldown: 0",
                "    server_start_notice: true",
                "    server_stop_notice: true",
                "",
                "    chat_image: false",
                "    image_previewer: false",
                "",
                "    player_join_patterns:",
                "      - \"([^\\\\s]+) joined the game\"",
                "    player_left_patterns:",
                "      - \"([^\\\\s]+) left the game\"",
                "    bot_names_pattern:",
                "      - \".*bot.*\"",
                "",
                "system:",
                "  bound_notice:          # 群成员未绑定时提示一次（10 分钟内不重复）",
                "    enable: false",
                "    exclude_ids:         # 这些用户的消息完全忽略（如 Q群管家）",
                "      -",
                "  config_check:          # #配置检验",
                "    enable: true",
                "  startup_command:       # 开服自动执行的命令（按顺序）",
                "    enable: false",
                "    commands:",
                "      # - \"gamerule keepInventory true\"",
                "      # - \"difficulty normal\"",
                "  ban_words:",
                "    enable: false",
                "  bound:",
                "    enable: true",
                "    max_bedrock_bound: 1",
                "    max_java_bound: 1",
                "    whitelist_add_with_bound: false",
                "    whitelist_remove_with_leave: true",
                "    player_name_pattern: \"\"",
                "  bound_notice:",
                "    enable: true",
                "    exclude_ids:",
                "      -",
                "  config_check:",
                "    enable: true",
                "  echo:",
                "    enable: true",
                "  key_words:",
                "    enable: true",
                "    admin_only: false",
                "    forward_to_other_connector: true",
                "    max_add_time: 30",
                "    cache_image: false",
                "  list:",
                "    enable: true",
                "    merge_bridge_results: true",
                "    bridge_timeout: 3",
                "    colon_separator: \":\"",
                "    comma_separator: \",\"",
                "    use_bot_list: false",
                "    bot_list_pattern: \"\\\\):\\\\s*(.+)\"",
                "    use_query_protocol: false",
                "    disable_player_ip_logger: false",
                "  tps:",
                "    enable: true",
                "    merge_bridge_results: true",
                "    bridge_timeout: 3",
                "  name:",
                "    enable: false",
                "  todo:",
                "    enable: true",
                "  announce:",
                "    enable: false          # 定时广播开关",
                "    groups:               # 播报目标群（留空走 notice/forward/group 回退链）",
                "      -",
                "    items:                # 每条：间隔秒数 + 内容（{online}/{max} 会替换）",
                "      # - interval: 1800",
                "      #   message: \"服务器在线 {online}/{max} 人，欢迎加入！\"",
                "  lag_alert:",
                "    enable: false          # 卡顿告警开关",
                "    tps_threshold: 15      # TPS 低于该值视为卡顿",
                "    sustain_seconds: 10    # 连续低于阈值多少秒才告警",
                "    cooldown_seconds: 300  # 告警冷却（防刷屏）",
                "    groups:               # 告警推送群（留空同上回退链）",
                "      -",
                "  vote:",
                "    enable: false          # 投票系统总开关",
                "    keywords:              # 表决关键词",
                "      yes: [\"111\", \"同意\", \"赞成\", \"yes\"]",
                "      no: [\"222\", \"反对\", \"拒绝\", \"no\"]",
                "      withdraw: [\"弃票\", \"撤回\", \"abstain\", \"withdraw\"]",
                "      delete: [\"删除投票\", \"delete_vote\"]",
                "    shutdown:              # 关服投票（内置类型）",
                "      enable: true",
                "      required_percentage: 1.0   # 通过所需同意比例（1.0 = 全员同意）",
                "      timeout: 300               # 超时秒数",
                "      keywords:",
                "        start: [\"关服\", \"关闭服务器\", \"shutdown\"]   # 精确匹配发起",
                "        consult: [\"要不要关服\", \"坏了坏了\"]          # 包含即发起（征求模式）",
                "");
    }
}
