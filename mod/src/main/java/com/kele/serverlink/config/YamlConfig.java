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
     * 默认配置文本（懒人版：说明块与配置项用空行隔开，照抄改一行即可）。
     *
     * <p>段名 {@code Kele}。改动模板时**必须**同步 {@code ConfigChecker}
     * 的校验项，否则会出现「模板里有、校验没有」或反之的不一致。
     */
    public static String defaultConfigYaml() {
        return String.join("\n",
                "# kele's ServerLink —— QQ ⇄ Minecraft 双向互通",
                "#",
                "# 只需要改一处就能用（三选一）：",
                "#   ⭐ 推荐：内置官方转接器（不用装任何外部程序）",
                "#      保持 type: onebot、onebot.mode: embedded，只填下面「方式 B」的 appid/secret",
                "#   连外部 OneBot 服务端（NapCat / Lagrange / gensokyo）：",
                "#      把 onebot.mode 改成 external，填下面「方式 A」的 host/port/token",
                "#   直连官方 WebSocket（功能较少）：",
                "#      把 type 改成 ws，填下面「方式 B」的 appid/secret",
                "#",
                "# 本文件与 keleserverlink.log 都在 config/keleserverlink/ 下；",
                "# 改完可在游戏内 /kele 重载配置 热重载（也可在群里发 #重载配置）。",
                "",
                "Kele:",
                "  command_prefix: \"#\"      # 群内命令前缀，例如 #绑定、#帮助",
                "  group_admin: false       # true = 群内只有管理员能发命令（普通群员只能 #帮助 / #klsl）",
                "  show_message_in_console: false  # true = 把 QQ 消息也打印到服务器控制台",
                "",
                "connector:",
                "  QQ:",
                "    source_name: \"QQ\"      # 显示在游戏内的来源名（会出现在转发前缀里）",
                "    enable: true           # false = 完全不连 QQ（游戏内聊天也不往 QQ 发）",
                "    enable_receive: true   # 是否接收 QQ 消息",
                "    enable_send: true      # 游戏内聊天是否往 QQ 发",
                "",
                "    connection:",
                "",
                "      # ================= 连接方式 =================",
                "      # onebot = OneBot v11 语义（下面 onebot.mode 再选内置/外部）",
                "      # ws     = 直连 QQ 官方 WebSocket（官方语义，功能较少）",
                "",
                "      type: onebot",
                "",
                "      # ---------- 方式 A：OneBot（type: onebot 时生效） ----------",
                "      # 三种连接方式（推荐 A2：一个 mod 全搞定，不用再跑 gensokyo）",
                "      #   ⭐ A2. onebot mode=embedded  推荐：内置官方 QQbot 转接器（重写版 gensokyo）",
                "      #        mod 自己连官方网关并转成 OneBot v11 语义，不需要任何外部程序；",
                "      #        此时下面 host/port/token 不用填，改填「方式 B」的 appid/secret；",
                "      #        绑定/投票/关键词等行为与「外面真跑一个 gensokyo」完全一致",
                "      #   A1. onebot mode=external  连外部 OneBot 服务端（NapCat/Lagrange/gensokyo）",
                "      #   B.  type: ws              直连官方 WebSocket（官方语义，功能较少）",
                "",
                "      onebot:",
                "        mode: embedded       # ⭐推荐 embedded（内置转接器）| external（连外部服务端）",
                "",
                "      # 在 NapCat / Lagrange / 任何 OneBot v11 实现里开启「正向 WebSocket 服务端」，",
                "      # 然后把地址端口填到这里。本 mod 只**主动连出去**，不监听任何端口。",
                "",
                "      host: 127.0.0.1      # OneBot 服务端地址（同机就是 127.0.0.1）",
                "      port: 15630          # OneBot 服务端的 WS 端口",
                "      path: \"/ws\"          # WS 路径，多数实现是 /ws",
                "      use_ssl: false       # 服务端是 wss 时改 true",
                "      token: \"\"            # OneBot 服务端设了 token 就必须填一致；没设留空",
                "      reconnect: 5         # 断线重连初始间隔（秒），失败会退避到最多 60 秒",
                "",
                "      # ---------- 方式 B：QQ 官方凭证（type: ws 或 onebot.mode=embedded 时生效） ----------",
                "",
                "      official:",
                "        use_sandbox: false    # 机器人未发布时必须设 true（用 sandbox 域名，否则收不到事件）",
                "        appid: \"\"            # 官方机器人的 AppID",
                "        secret: \"\"           # 官方机器人的 AppSecret",
                "        send_throttle_min: 0.5   # 发送节流下限（秒，避免触发官方频率限制）",
                "        send_throttle_max: 1.5   # 发送节流上限",
                "        cache_attachments: true  # 缓存图片附件（官方链接会过期）",
                "        intents:                 # 订阅哪些事件（按你的机器人权限开）",
                "          group_at_messages: true   # 群里 @机器人 的消息（最常用）",
                "          c2c_messages: false       # 好友私聊",
                "          direct_message: false     # 频道私信",
                "          guild_messages: false     # 频道消息",
                "          interaction: false        # 交互事件（按钮等）",
                "",
                "    permissions:",
                "",
                "      # 管理员号（能用 #执行 / #重载配置 / #违禁词 等）",
                "      # · 外部 OneBot 服务端：填真实 QQ 号",
                "      # · 内置转接器 / ws 直连：官方协议拿不到真实号，填**虚拟号**",
                "      #   （群里发 #我是谁 可查自己的虚拟号，9 位数字）",
                "",
                "      admin_ids:",
                "        -",
                "",
                "      # 这些群里的**所有人**都算管理员（谨慎使用）",
                "",
                "      admin_group_ids:",
                "        -",
                "",
                "      # 要监听的 QQ 群号：留空 = 所有群都处理；填了就只处理这些群",
                "",
                "      group_ids:",
                "        -",
                "",
                "      # 游戏内聊天转发到哪些群：留空 = 用上面的 group_ids",
                "",
                "      forward_group_ids:",
                "        -",
                "",
                "      # 进出/成就/死亡等通知发到哪些群：留空 = 依次回退 forward_group_ids → group_ids",
                "",
                "      notice_forward_groups:",
                "        -",
                "      friend_is_admin: false   # true = 私聊机器人的人也当管理员（仅限私聊）",
                "",
                "      # 给群起个好记的名字（游戏内显示用），群号: 群名",
                "",
                "      custom_group_name:",
                "",
                "        # \"123456\": 我的生存服群",
                "",
                "    # 游戏内聊天 → QQ 的格式模板（按权重随机选一条；{display_name}={source_name}，{sender}=玩家名）",
                "",
                "    chat_templates:",
                "      - \"({display_name}) {sender}: \": 1",
                "      - \"[{display_name}] {sender}: \": 1",
                "      - \"{display_name} | {sender} 说：\": 1",
                "      - \"{display_name} 的 {sender} : \": 1",
                "",
                "    others:",
                "      forward_other_bot: false  # true = 也转发其他机器人发的消息（默认过滤，防回声死循环）",
                "      recall_notice: true       # 群消息撤回时在游戏内提示（仅 onebot 模式）",
                "      change_group_card: true   # 绑定时是否修改群名片",
                "",
                "  minecraft:",
                "    source_name: \"Minecraft\"  # 显示在 QQ 里的来源名",
                "    enable: true               # false = 不往游戏里注入任何 QQ 消息",
                "    enable_receive: true       # 是否接收转发进游戏",
                "    enable_send: true          # 游戏内聊天是否往外发",
                "",
                "    native_chat:",
                "      enable: true             # false = 完全不注入游戏聊天框",
                "      show_group_prefix: true  # 是否显示「[群名]」前缀",
                "      prefix_color: \"\"          # 前缀颜色，如 gold / aqua / \"#FFAA00\"，留空用默认",
                "",
                "    mc_achievement: true       # 成就播报到 QQ",
                "    mc_death: true             # 死亡播报到 QQ",
                "    player_join_notice: true   # 玩家进服播报",
                "    player_left_notice: true   # 玩家退服播报",
                "    bot_join_notice: true      # 假人（机器人）进服是否播报",
                "    bot_left_notice: true      # 假人退服是否播报",
                "    player_notice_cooldown: 0  # 进出播报冷却（秒）：>0 时延迟播报，闪退/重连不刷屏",
                "    server_start_notice: true  # 开服通知",
                "    server_stop_notice: true   # 关服通知",
                "",
                "    chat_image: false          # true = QQ 图片转 CICode（需客户端装 ChatImage 等能解析的 mod）",
                "    image_previewer: false     # true = 用 ImagePreview 的 [img] 格式（兼容该类客户端）",
                "",
                "    bot_names_pattern:         # 匹配这些名字的当成假人，不播报进出",
                "      - \".*bot.*\"",
                "",
                "system:",
                "  bound_notice:               # 群里有人发言但没绑定时提示他绑定",
                "    enable: false",
                "    exclude_ids:              # 这些 QQ 的消息完全忽略（如 Q群管家）",
                "      -",
                "  config_check:               # 允许 #配置检验",
                "    enable: true",
                "  startup_command:            # 开服自动执行的服务器命令（按顺序）",
                "    enable: false",
                "    commands:",
                "",
                "      # - \"gamerule keepInventory true\"",
                "      # - \"difficulty normal\"",
                "",
                "  ban_words:",
                "    enable: false             # true = 启用违禁词拦截（命中不进游戏）",
                "  bound:",
                "    enable: true              # 绑定系统总开关",
                "    max_bedrock_bound: 1      # 每个 QQ 最多绑几个基岩版 ID",
                "    max_java_bound: 1         # 每个 QQ 最多绑几个 Java 版 ID",
                "    whitelist_add_with_bound: false   # 绑定时自动加白名单",
                "    whitelist_remove_with_leave: true # 解绑时自动移出白名单",
                "    player_name_pattern: \"\"   # 游戏 ID 允许的正则，留空不校验",
                "  key_words:",
                "    enable: true              # 关键词自动回复",
                "  todo:",
                "    enable: true              # 群内待办",
                "  announce:",
                "    enable: false             # 定时广播",
                "    groups:                   # 发到哪些群（留空 = notice→forward→group 回退）",
                "      -",
                "    items:                    # 每条广播：间隔秒数 + 内容（{online}/{max} 会替换）",
                "",
                "      # - interval: 1800",
                "      #   message: \"服务器在线 {online}/{max} 人，欢迎加入！\"",
                "",
                "  lag_alert:",
                "    enable: false             # 卡顿告警",
                "    tps_threshold: 15         # TPS 低于该值算卡顿",
                "    sustain_seconds: 10       # 连续多少秒才告警",
                "    cooldown_seconds: 300     # 告警冷却",
                "    groups:                   # 告警发到哪些群（留空同上回退）",
                "      -",
                "  vote:",
                "    enable: false             # 投票系统（群里发「关服」发起）",
                "    keywords:",
                "      yes: [\"111\", \"同意\", \"赞成\", \"yes\"]",
                "      no: [\"222\", \"反对\", \"拒绝\", \"no\"]",
                "      withdraw: [\"弃票\", \"撤回\", \"abstain\", \"withdraw\"]",
                "      delete: [\"删除投票\", \"delete_vote\"]",
                "    shutdown:                 # 关服投票（内置类型）",
                "      enable: true",
                "      required_percentage: 1.0   # 通过所需同意比例（1.0 = 全员同意）",
                "      timeout: 300               # 超时秒数",
                "      keywords:",
                "        start: [\"关服\", \"关闭服务器\", \"shutdown\"]",
                "        consult: [\"要不要关服\", \"坏了坏了\"]",
                "");
    }
}
