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
import java.util.Set;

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
    /** 日志（配置补齐等）。 */
    private static final com.kele.serverlink.util.KeleFileLog LOGGER =
            com.kele.serverlink.util.KeleFileLog.get("YamlConfig");


    private final Path file;
    private volatile Map<String, Object> root = new LinkedHashMap<>();
    private long lastModified;
    /**
     * 上次读盘/写盘时磁盘上的原文。保存前与当前磁盘内容比对：
     * 不一致说明有人在外部编辑过，拒绝覆盖（而不是用旧内存值抹掉外部编辑）。
     * null = 尚未加载过。
     */
    private volatile String baselineText;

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
    public synchronized void load() throws IOException {
        if (file == null) {
            return;
        }
        if (!Files.exists(file)) {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String def = defaultConfigYaml();
            writeAtomic(file, def);
            root = MiniYaml.parse(def);
            baselineText = def;
            lastModified = Files.getLastModifiedTime(file).toMillis();
            return;
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        baselineText = text;
        // 配置迁移：模组更新后把用户配置值迁到新模板（MD5 缓存防重复）。
        // 完全隔离：任何异常都只记日志，不影响 mod 启动。
        try {
            migrateIfNeeded(text);
        } catch (Throwable e) {
            LOGGER.warn("[配置] 迁移失败，已跳过（不影响启动）：{}", e.toString());
        }
        lastModified = Files.getLastModifiedTime(file).toMillis();
    }

    /**
     * 配置迁移（模组更新后的无感切换）：
     *
     * <p><b>流程（用户方案）</b>：
     * <ol>
     *   <li>旧配置解析成树（解析不了就跳过，绝不碰用户文件）</li>
     *   <li>取新版默认模板的 MD5，与 {@code .template.md5} 缓存比对；
     *       一致 → 模板没变，什么都不做（防止重复改写）</li>
     *   <li>不一致 → 用 {@link ConfigDiff#mergeText} 生成新配置：
     *       骨架 = 新模板（注释更新到新版说明），值 = 旧配置的值</li>
     *   <li>写回前备份 .bak；写回后把新模板的 MD5 存入缓存</li>
     * </ol>
     *
     * <p><b>为什么用 MD5 缓存</b>：模板里带版本号等会变的内容，如果每次启动
     * 都「合并 → 写回」，即使内容没变也会动文件（mtime 变、用户困惑）。
     * MD5 相同 = 模板没升级 = 跳过，一次迁移只发生一次。
     */
    private void migrateIfNeeded(String userText) {
        try {
            String defYaml = defaultConfigYaml();
            String newMd5 = md5Hex(defYaml);
            Path md5File = file.resolveSibling(file.getFileName() + ".template.md5");

            // 1) 模板没变 → 跳过（防止重复修改）
            if (Files.exists(md5File)) {
                String cached = Files.readString(md5File, StandardCharsets.UTF_8).trim();
                if (cached.equals(newMd5)) {
                    return;
                }
            }

            // 2) 解析旧配置；解析失败绝不碰用户文件
            Map<String, Object> oldRoot;
            try {
                oldRoot = MiniYaml.parse(userText);
            } catch (Exception e) {
                // 不更新 MD5 缓存：用户修好格式后下次启动还能重试迁移，
                // 否则这次模板升级会被永久跳过。
                LOGGER.warn("[配置] 现有配置格式无法解析，跳过配置迁移（原文件未改动）");
                return;
            }

            // 别名归一化后再合并与校验：旧路径的值落在新路径，
            // 拿原树校验会误判丢失、每次启动重复拒绝迁移。
            Map<String, Object> normalized = ConfigDiff.normalizeAliases(oldRoot);

            // 3) 生成合并文本（骨架=新模板，值=旧配置）
            String merged = ConfigDiff.mergeText(defYaml, normalized);
            if (merged == null || merged.trim().isEmpty()) {
                return;
            }

            // 先做语义校验，避免模板合并吞掉未知字段、动态群名或整个列表。
            Map<String,Object> checked = MiniYaml.parse(merged);
            if (!preserves(normalized,checked)) {
                LOGGER.warn("[配置] 新模板未能完整保留原设置，保留原文件。请对照 config.yml.example 手工合并。");
                Path example = file.resolveSibling(file.getFileName() + ".example");
                if (!Files.exists(example)
                        || !Files.readString(example, StandardCharsets.UTF_8).equals(defYaml)) {
                    writeAtomic(example, defYaml);
                }
                // 内存里先用归一化后的值，旧别名配置本次运行也能生效。
                root = normalized;
                return;
            }
            if (!userText.equals(merged)) {
                if (!Files.readString(file).equals(userText)) throw new IOException("迁移期间配置被编辑，请重试");
                Path backup=file.resolveSibling(file.getFileName()+".migration-"
                        +System.currentTimeMillis()+"-"+java.util.UUID.randomUUID()+".bak");
                writeAtomic(backup, userText);
                replaceConfig(merged);
                LOGGER.info("[配置] 迁移备份：{}",backup);
            }
            root = checked;
            baselineText = merged;
            writeAtomic(md5File, newMd5);
            lastModified = Files.getLastModifiedTime(file).toMillis();
            LOGGER.info("[配置] 模组配置模板已更新，用户的配置值已迁移到新格式（原设置已校验）");
        } catch (Exception e) {
            LOGGER.warn("[配置] 迁移失败，沿用现有配置（不影响启动）：{}", e.toString());
        }
    }

    /** 字符串 MD5 → 32 位小写十六进制。 */
    private static String md5Hex(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }

    /**
     * 重新读盘（热重载）。
     *
     * <p><b>必须强制读盘</b>：{@link #load()} 带 mtime 短路（文件修改时间没变
     * 就跳过重读），而热重载场景下用户刚改完文件 —— 某些编辑器/文件系统会
     * 保留或同秒时间戳，导致 reload 读到旧值（真机验证：用户填了
     * appid/secret 后 reload，日志仍报「未配置」）。所以这里直接读。
     */
    public synchronized void reload() throws IOException {
        if (file == null || !Files.exists(file)) {
            return;
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        baselineText = text;
        lastModified = Files.getLastModifiedTime(file).toMillis();
    }

    private static boolean preserves(Object old, Object next) {
        if (old instanceof Map<?,?> map && next instanceof Map<?,?> target) {
            for (var entry : map.entrySet()) {
                if (!target.containsKey(entry.getKey()) || !preserves(entry.getValue(),target.get(entry.getKey()))) return false;
            }
            return true;
        }
        return ConfigDiff.valuesEqual(old, next);
    }

    private void replaceConfig(String text) throws IOException {
        writeAtomic(file, text);
    }

    /**
     * 原子写：唯一临时文件（防并发互截与固定 .tmp 符号链接跟随）+ fsync +
     * 原子移动。目标是符号链接时写其指向的真实文件，保留链接本身。
     */
    static void writeAtomic(Path target, String text) throws IOException {
        Path dest = target.toAbsolutePath();
        if (Files.isSymbolicLink(dest)) {
            dest = dest.toRealPath();
        }
        Path parent = dest.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent, "kele-", ".tmp");
        try {
            try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(
                    tmp, java.nio.file.StandardOpenOption.WRITE)) {
                java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(
                        text.getBytes(StandardCharsets.UTF_8));
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            }
            try {
                Files.move(tmp, dest,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * 保存：优先沿用现有注释与布局（mergeText 回填），校验后才替换。
     *
     * <p>磁盘内容与上次读盘基线不一致时拒绝保存 —— 说明配置被外部编辑过，
     * 用内存里的旧值覆盖会抹掉外部修改；调用方应先 reload 再改。
     */
    public synchronized void save() throws IOException {
        if (file == null) return;
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        boolean exists = Files.exists(file);
        if (exists && baselineText == null) {
            throw new IOException("配置尚未加载，拒绝覆盖已有文件: " + file);
        }
        if (!exists && baselineText != null) {
            throw new IOException("配置文件已被外部删除，拒绝用内存值重建: " + file);
        }
        String original = exists ? Files.readString(file, StandardCharsets.UTF_8)
                : defaultConfigYaml();
        if (exists && !original.equals(baselineText)) {
            throw new IOException("配置已被外部修改，请先重载配置再保存: " + file);
        }
        String text = ConfigDiff.mergeText(original, root);
        if (!roundTrips(text)) {
            text = MiniYaml.dump(root);
            if (!roundTrips(text)) {
                throw new IOException("配置回读不一致，未覆盖原文件");
            }
            LOGGER.warn("[配置] 注释保留合并失败，已回退为无注释写出（原文件见 .bak）");
        }
        if (exists) {
            if (original.equals(text)) {
                baselineText = text;
                return;
            }
            writeAtomic(file.resolveSibling(file.getFileName() + ".bak"), original);
            // 落盘前再确认一次，缩小外部编辑被覆盖的窗口。
            if (!Files.readString(file, StandardCharsets.UTF_8).equals(original)) {
                throw new IOException("配置已被外部修改，请先重载配置再保存: " + file);
            }
        }
        replaceConfig(text);
        baselineText = text;
        lastModified = Files.getLastModifiedTime(file).toMillis();
    }

    private boolean roundTrips(String text) {
        try {
            return ConfigDiff.valuesEqual(root, MiniYaml.parse(text));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 菜单只允许改动已加载的单个叶子。外部编辑或回读不一致时保留原文件。 */
    public synchronized boolean editExisting(String path, Object expected, Object value) throws IOException {
        if (file == null || !contains(path)
                || !ConfigDiff.valuesEqual(getRaw(path, null), expected)) return false;
        if (getRaw(path, null) instanceof Map) return false;
        String before = Files.readString(file, StandardCharsets.UTF_8);
        if (baselineText == null || !before.equals(baselineText)) return false;
        Map<String,Object> copy = MiniYaml.parse(before);
        if (!ConfigDiff.valuesEqual(copy, root)) return false;
        YamlConfig updated = new YamlConfig(null);
        updated.replaceRoot(copy);
        updated.set(path, value);
        String after = ConfigDiff.editLeaf(before, path, value);
        if (!ConfigDiff.valuesEqual(copy, MiniYaml.parse(after))) {
            throw new IOException("修改后配置无法回读");
        }
        if (!Files.readString(file, StandardCharsets.UTF_8).equals(before)) return false;
        writeAtomic(file.resolveSibling(file.getFileName() + ".bak"), before);
        replaceConfig(after);
        root = copy;
        baselineText = after;
        lastModified = Files.getLastModifiedTime(file).toMillis();
        return true;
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
        if (path == null || path.isEmpty()) {
            return defaultValue;
        }
        String[] parts = path.split("\\.", -1);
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
        if (path == null || path.isEmpty()) {
            return false;
        }
        String[] parts = path.split("\\.", -1);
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

    /**
     * 命令命名空间（{@code Kele.command_namespace}，默认 {@code kele}）。
     *
     * <p>用法：{@code #kele 状态}、{@code #kele 在线}。群里有别的插件时，
     * 短名（{@code #状态}、{@code #在线}）很容易和对方的同名命令撞车，
     * 导致一条消息收到两份互不相干的回复（真机反馈）。命名空间形式
     * 天然不撞名。
     *
     * <p>设为空字符串则禁用命名空间形式。
     */
    public String getCommandNamespace() {
        return getString("Kele.command_namespace", "kele").trim();
    }

    /**
     * 是否允许不带命名空间的短名命令（{@code Kele.command_allow_short}，默认 true）。
     *
     * <p>群里有别的插件且短名撞车时，可以把它关掉，只保留
     * {@code #kele xxx} 形式。
     */
    public boolean isShortCommandAllowed() {
        return getBoolean("Kele.command_allow_short", true);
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
        if (path == null || path.isEmpty() || path.startsWith(".")
                || path.endsWith(".") || path.contains("..")) {
            throw new IllegalArgumentException("非法配置路径: " + path);
        }
        String[] parts = path.split("\\.", -1);
        for (String part : parts) {
            if (part.isBlank()) {
                throw new IllegalArgumentException("非法配置路径: " + path);
            }
        }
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
     * 默认配置文本（分段式排版：每段有分隔线，说明集中在段首，
     * 配置项只留短行尾注释）。
     *
     * <p>段名 {@code Kele}。改动模板时**必须**同步 {@code ConfigChecker}
     * 的校验项，否则会出现「模板里有、校验没有」或反之的不一致。
     */
    public static String defaultConfigYaml() {
        return String.join("\n",
                "# ============================================================================",
                "#  kele's ServerLink —— QQ ⇄ Minecraft 双向互通",
                "# ============================================================================",
                "#  三步：把 jar 放进 mods/ → 启动一次服务器 → 改下面的「连接方式」",
                "#  本文件与 keleserverlink.log 都在 config/keleserverlink/ 下",
                "#  改完热重载：游戏内 /kele 重载配置，或在群里发 #重载配置",
                "# ============================================================================",
                "",
                "# ============================================================================",
                "#  连接方式（三选一，⭐ 推荐第一个）",
                "# ============================================================================",
                "#",
                "#  ⭐ embedded —— 内置官方转接器（只装这个 mod，不需要任何外部程序）",
                "#     怎么配：保持 type: onebot、onebot.mode: embedded",
                "#             只填下面「方式 B」的 appid / secret",
                "#",
                "#  external —— 你已经跑着 NapCat / Lagrange / gensokyo",
                "#     怎么配：把 onebot.mode 改成 external",
                "#             填下面「方式 A」的 host / port / token",
                "#",
                "#  ws —— 直连官方 WebSocket（官方语义，功能比 onebot 少）",
                "#     怎么配：把 type 改成 ws",
                "#             填下面「方式 B」的 appid / secret",
                "#",
                "# ============================================================================",
                "",
                "Kele:",
                "  # ---- 基础 ----",
                "  command_prefix: \"#\"              # 群内命令前缀",
                "  group_admin: false               # true = 群里只有管理员能发命令",
                "  show_message_in_console: false   # true = QQ 消息也打印到服务器控制台",
                "",
                "connector:",
                "  QQ:",
                "    # ---- 开关 ----",
                "    source_name: \"QQ\"              # 游戏内显示的来源名",
                "    enable: true                   # false = 完全不连 QQ",
                "    enable_receive: true           # 是否接收 QQ 消息",
                "    enable_send: true              # 游戏内聊天是否往 QQ 发",
                "",
                "    connection:",
                "      type: onebot                 # onebot（下面再选内置/外部）| ws（直连官方）",
                "",
                "      # ---- 内置转接器还是外部服务端（二选一）----",
                "      onebot:",
                "        mode: embedded             # ⭐ embedded（内置，推荐）| external（连外部）",
                "",
                "      # ---- 方式 A：外部 OneBot 服务端（mode: external 时生效）----",
                "      host: 127.0.0.1              # OneBot 服务端地址",
                "      port: 15630                  # OneBot 服务端 WS 端口",
                "      path: \"/ws\"                  # WS 路径，多数实现是 /ws",
                "      use_ssl: false               # 服务端是 wss 时改 true",
                "      token: \"\"                    # 与服务端 token 保持一致，没设留空",
                "      reconnect: 5                 # 断线重连初始间隔（秒）",
                "",
                "      # ---- 方式 B：QQ 官方凭证（mode: embedded 或 type: ws 时生效）----",
                "      official:",
                "        use_sandbox: false         # 机器人未发布时改 true（否则收不到事件）",
                "        appid: \"\"                  # 官方机器人 AppID",
                "        secret: \"\"                 # 官方机器人 AppSecret",
                "        send_throttle_min: 0.5     # 发送节流下限（秒）",
                "        send_throttle_max: 1.5     # 发送节流上限",
                "        cache_attachments: true    # 缓存图片附件（官方链接会过期）",
                "        intents:                   # 订阅哪些事件（按机器人已开通权限选）",
                "          group_at_messages: true  # 群里 @机器人 的消息",
                "          c2c_messages: false      # 好友私聊",
                "          direct_message: false    # 频道私信",
                "          guild_messages: false    # 频道消息",
                "          interaction: false       # 交互事件（按钮等）",
                "",
                "    # ---- 权限 ----",
                "    permissions:",
                "      admin_ids:                   # 管理员（能用 #执行 / #重载配置 等）",
                "        -                          # · 外部 OneBot：填真实 QQ 号",
                "                                   # · 内置/ws：填虚拟号（群里发 #我是谁 可查）",
                "      admin_group_ids:             # 这些群里所有人都是管理员（谨慎）",
                "        -",
                "      group_ids:                   # 监听的 QQ 群号；留空 = 所有群都处理",
                "        -",
                "      forward_group_ids:           # 游戏内聊天转发到哪些群；留空 = 用上面 group_ids",
                "        -",
                "      notice_forward_groups:       # 进出/成就/死亡通知发到哪些群；留空 = 依次回退",
                "        -",
                "      friend_is_admin: false       # true = 私聊机器人的人也算管理员",
                "      custom_group_name:           # 群号: 群名（游戏内显示用）",
                "        # \"123456\": 我的生存服群",
                "",
                "    # ---- 游戏内聊天 → QQ 的格式（按权重随机选一条）----",
                "    # 占位符：{display_name} = 上面的 source_name，{sender} = 玩家名",
                "    chat_templates:",
                "      - \"({display_name}) {sender}: \": 1",
                "      - \"[{display_name}] {sender}: \": 1",
                "      - \"{display_name} | {sender} 说：\": 1",
                "      - \"{display_name} 的 {sender} : \": 1",
                "",
                "    # ---- 其他 ----",
                "    others:",
                "      forward_other_bot: false     # true = 也转发其他机器人（默认过滤，防回环）",
                "      recall_notice: true          # 群消息撤回时游戏内提示（仅 onebot）",
                "      change_group_card: true      # 绑定时是否修改群名片",
                "",
                "  minecraft:",
                "    # ---- 基础 ----",
                "    source_name: \"Minecraft\"       # 显示在 QQ 里的来源名",
                "    enable: true                   # false = 不往游戏注入任何 QQ 消息",
                "    enable_receive: true           # 是否接收转发进游戏",
                "    enable_send: true              # 游戏内聊天是否往外发",
                "",
                "    # ---- 游戏内聊天显示 ----",
                "    native_chat:",
                "      enable: true                 # false = 完全不注入游戏聊天框",
                "      show_group_prefix: true      # 是否显示「[群名]」前缀",
                "      prefix_color: \"\"              # 前缀颜色，如 gold / \"#FFAA00\"，留空默认",
                "",
                "    # ---- 播报开关 ----",
                "    mc_achievement: true           # 成就播报",
                "    mc_death: true                 # 死亡播报",
                "    player_join_notice: true       # 玩家进服播报",
                "    player_left_notice: true       # 玩家退服播报",
                "    bot_join_notice: true          # 假人进服是否播报",
                "    bot_left_notice: true          # 假人退服是否播报",
                "    player_notice_cooldown: 0      # 进出播报冷却（秒）：>0 时延迟播报，防重连刷屏",
                "    server_start_notice: true      # 开服通知",
                "    server_stop_notice: true       # 关服通知",
                "",
                "    # ---- 图片 ----",
                "    chat_image: false              # true = QQ 图片转 CICode（需客户端装 ChatImage）",
                "    image_previewer: false         # true = 用 ImagePreview 的 [img] 格式",
                "",
                "    # ---- 假人过滤 ----",
                "    bot_names_pattern:             # 匹配这些名字的当假人，不播报进出",
                "      - \".*bot.*\"",
                "",
                "  # ---- Telegram（v1.0.4 新增，可与 QQ 同时开）----",
                "  Telegram:",
                "    enable: false                  # true = 启用 Telegram 通道",
                "    source_name: \"Telegram\"        # 游戏内显示的来源名",
                "    token: \"\"                      # BotFather 给的 bot token",
                "    proxy: \"\"                      # 可选代理，如 http://127.0.0.1:7890",
                "    poll_timeout: 30               # 长轮询挂起秒数（最长 50）",
                "    receive_private: true          # true = 也处理私聊消息（没绑群时可直接私聊）",
                "    permissions:",
                "      admin_ids:                   # 管理员（TG 的 user_id）",
                "        -",
                "      admin_group_ids:             # 这些群里所有人都是管理员",
                "        -",
                "      group_ids:                   # 监听的群/频道 chat_id；留空 = 全部",
                "        -",
                "      forward_group_ids:           # 游戏内聊天转发到哪些 chat_id",
                "        -",
                "      notice_forward_groups:       # 进出/成就/死亡播报到哪些 chat_id",
                "        -",
                "      config_chat_ids:             # 允许在群里改配置的 chat_id（留空 = 只能私聊改）",
                "        -",
                "      friend_is_admin: false       # true = 私聊机器人的人也算管理员",
                "      custom_group_name:           # chat_id: 群名（游戏内显示用）",
                "        # \"-1001234567890\": 我的生存服群",
                "",
                "  # ---- Discord（v1.0.4 新增，可与 QQ 同时开）----",
                "  Discord:",
                "    enable: false                  # true = 启用 Discord 通道",
                "    source_name: \"Discord\"         # 游戏内显示的来源名",
                "    token: \"\"                      # Bot 的 token",
                "    proxy: \"\"                      # 可选代理",
                "    guild_ids:                     # 只处理这些服务器（guild）id；留空 = 全部",
                "      -",
                "    receive_private: true          # true = 也处理私信（没绑群时可直接私聊）",
                "    permissions:",
                "      admin_ids:                   # 管理员（DC 的 user_id）",
                "        -",
                "      admin_group_ids:             # 这些频道里所有人都是管理员",
                "        -",
                "      group_ids:                   # 监听的频道 id；留空 = 全部",
                "        -",
                "      forward_group_ids:           # 游戏内聊天转发到哪些频道 id",
                "        -",
                "      notice_forward_groups:       # 播报到哪些频道 id",
                "        -",
                "      config_chat_ids:             # 允许在频道里改配置的频道 id",
                "        -",
                "      friend_is_admin: false       # true = 私信的人也算管理员",
                "      custom_group_name:           # 频道 id: 群名",
                "        # \"123456789012345678\": 我的生存服频道",
                "",
                "# ============================================================================",
                "#  MCDR 命令转发（可选）",
                "# ============================================================================",
                "#  在 QQ 里发 #mcdr !!MCDR reload / #mcdr !!qb make 备份",
                "#  原理：mod 把命令写进 config/keleserverlink/mcdr_bridge.json，由 MCDR 插件",
                "#        以 console 身份执行并回传结果（不占端口、无需在线玩家）。",
                "#  需要先装 kele_mod_updater.mcdr 插件（发 #安装插件 自动安装）。",
                "# ============================================================================",
                "",
                "mcdr:",
                "  enable: true                     # 允许 #mcdr 转发",
                "",
                "system:",
                "  # ---- 启动自检 ----",
                "  self_test:",
                "    auto: false                    # 启动后自动跑一次 /kele test 并写入 selftest-latest.txt",
                "  # ── 社区管理 ｜ 工单/反馈不填管理群也能用（本地登记，游戏内菜单处理）。",
                "  community:",
                "    staff_session: ''              # 例如 'QQ:123456' 或 'Discord:频道ID'，可选：填了反馈/申请会同步通知到该群，不填则只在游戏内菜单里看",
                "    approval: false                # 开启后普通玩家用 #申请 Steve 理由，需同时开启绑定和自动加白",
                "    shared_dir: ''                 # 多服共用的可信绝对目录，所有实例需有读写权限",
                "    server_id: ''                  # 本服唯一英文代号，如 survival，不同服不可重复",
                "    discord_guild: ''              # Discord 服务器 ID，不是频道 ID",
                "    discord_role: ''               # 绑定玩家身份组 ID；只用普通成员组，机器人需有管理身份组权限",
                "    weekly_time: ''                # 每周一发送上周报告，例如 '09:00'，沿用日报收件群",
                "  # ── 在线统计 ｜ 默认可用，群里发送 #在线统计 6h ──",
                "  # ① 改 name 设置图片左上角名称；② 选主题；③ 需要日报才填写最后两项。",
                "  # 机器人命令前缀可自定义。改完保存后执行 /kele reload，再用 /kele test 检查。",
                "  online_report:                  # 群内发 #在线统计 6h，每分钟记录一次，保留 90 天",
                "    enable: true",
                "    filter_bots: true              # 沿用 bot_names_pattern",
                "    name: Minecraft               # 图上显示的服务器名称",
                "    theme: light                  # light 浅色 / dark 深色",
                "    daily_time: ''                # 例如 '21:00'，空值关闭日报，服务器本地时间",
                "    daily_groups: []              # 仅限通知目标，如 ['QQ:123456','Telegram:-100123','Discord:123456']",
                "  # ---- 绑定提醒 / 配置检验 / 启动指令 ----",
                "  bound_notice:                    # 群里没绑定的人发言时提示他绑定",
                "    enable: false",
                "    exclude_ids:                   # 这些 QQ 的消息完全忽略（如 Q群管家）",
                "      -",
                "  config_check:                    # 允许 #配置检验",
                "    enable: true",
                "  update:                          # #检查更新（只查不下载）",
                "    # 默认走网页重定向（github.com/.../releases/latest），不消耗 API 额度、不需要 token",
                "    # 只有网页方式失败时才会用 GitHub API —— 此时可填下面两项提额度/换源",
                "    github_token: \"\"                # 可选：GitHub Token（API 方式 60 次/小时 → 5000 次/小时）",
                "    api_mirror: \"\"                  # 可选：API 镜像完整地址（如 https://你的镜像/api.github.com/repos/.../releases/latest）",
                "    # 下载加速前缀（逗号分隔）：直链与原地址都失败时依次重试。",
                "    # 留空 = 只用 GitHub 原始地址。实测可用的有 ghproxy.net / gh-proxy.com。",
                "    # 注意：第三方加速源不由本项目控制，请自行判断风险。",
                "    download_mirror: \"https://ghproxy.net/,https://gh-proxy.com/\"",
                "  startup_command:                 # 开服自动执行的服务器命令（按顺序）",
                "    enable: false",
                "    commands:",
                "      # - \"gamerule keepInventory true\"",
                "      # - \"difficulty normal\"",
                "",
                "  # ---- 各系统开关 ----",
                "  ban_words:",
                "    enable: false                  # 违禁词拦截（命中不进游戏）",
                "  bound:",
                "    enable: true                   # 绑定系统",
                "    max_bedrock_bound: 1           # 每个 QQ 最多绑几个基岩版 ID",
                "    max_java_bound: 1              # 每个 QQ 最多绑几个 Java 版 ID",
                "    whitelist_add_with_bound: false    # 绑定时自动加白名单",
                "    whitelist_remove_with_leave: true  # 解绑时自动移出白名单",
                "    player_name_pattern: \"\"        # 游戏 ID 允许的正则，留空不校验",
                "  key_words:",
                "    enable: true                   # 关键词自动回复",
                "  todo:",
                "    enable: true                   # 群内待办",
                "",
                "  # ---- 定时广播 ----",
                "  announce:",
                "    enable: false",
                "    ingame: true                   # 同时用 title 指令在游戏内播报（大标题）",
                "    groups:                        # 发到哪些群（留空 = notice→forward→group 回退）",
                "      -",
                "    items:                         # 每条：间隔秒数 + 内容（{online}/{max} 会替换）",
                "      # 常规：每 30 分钟一次",
                "      # - interval: 1800",
                "      #   message: \"服务器在线 {online}/{max} 人，欢迎加入！\"",
                "      # 只在周末：星期里任选（sat/sun 或 周六/周日 或 6/7）",
                "      # - interval: 3600",
                "      #   message: \"周末活动开启，双倍经验！\"",
                "      #   weekdays: [sat, sun]",
                "      # 只在每天 20:00-22:00 之间（可跨午夜，如 22:00-02:00）",
                "      # - interval: 600",
                "      #   message: \"夜间时段，注意休息~\"",
                "      #   time_from: \"20:00\"",
                "      #   time_to: \"22:00\"",
                "      # 一次性：到点只发一次（写成过去的时间则不会再发）",
                "      # - message: \"新年快乐！\"",
                "      #   at: \"2027-01-01 00:00\"",
                "      # 组合：只在周末的 21:00-23:00 发",
                "      # - interval: 900",
                "      #   message: \"周末夜间活动进行中\"",
                "      #   weekdays: [sat, sun]",
                "      #   time_from: \"21:00\"",
                "      #   time_to: \"23:00\"",
                "",
                "  # ---- 卡顿告警 ----",
                "  lag_alert:",
                "    enable: true                   # TPS 低于阈值时推送卡顿告警（默认开启）",
                "    tps_threshold: 17              # TPS 低于此值算卡顿（20=满速）",
                "    tick_ms_threshold: 100         # 平均每 tick 超过此毫秒数也算卡顿",
                "    sustain_seconds: 2             # 连续多少秒才告警（两条件任一满足即算卡顿）",
                "    cooldown_seconds: 300          # 告警冷却（防刷屏）",
                "    groups:                        # 告警发到哪些群（留空同上回退）",
                "      -",
                "",
                "  # ---- 投票 ----",
                "  vote:",
                "    enable: false                  # 群里发「关服」即可发起投票",
                "    keywords:",
                "      yes: [\"111\", \"同意\", \"赞成\", \"yes\"]",
                "      no: [\"222\", \"反对\", \"拒绝\", \"no\"]",
                "      withdraw: [\"弃票\", \"撤回\", \"abstain\", \"withdraw\"]",
                "      delete: [\"删除投票\", \"delete_vote\"]",
                "    shutdown:                      # 关服投票（内置类型）",
                "      enable: true",
                "      required_percentage: 1.0     # 通过所需同意比例（1.0 = 全员同意）",
                "      timeout: 300                 # 超时秒数",
                "      keywords:",
                "        start: [\"关服\", \"关闭服务器\", \"shutdown\"]",
                "        consult: [\"要不要关服\", \"坏了坏了\"]",
                "",
                "");
    }
}
