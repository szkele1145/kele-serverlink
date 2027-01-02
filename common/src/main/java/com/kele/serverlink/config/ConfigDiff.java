package com.kele.serverlink.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配置差异比对：找出「新版默认配置里有、用户现有配置里没有」的项，
 * 并生成**只追加**的 YAML 片段。
 *
 * <p><b>为什么不能用 {@link YamlConfig#save()}</b>：它用
 * {@code MiniYaml.dump(root)} 重写整个文件，只输出数据、**丢掉所有注释**。
 * 用户 config.yml 里全是自己写的说明和调过的参数，重写一次就全没了。
 *
 * <p>这里的做法：只把**缺失的键**连同默认模板里对应的注释块一起，
 * 追加到用户文件末尾。原文件内容一个字不动 → 注释、格式、用户改过的值
 * 全部保留。
 *
 * <p>支持的默认模板格式（本项目自己生成的，格式固定）：
 * <pre>
 *   key: value          标量
 *   key:                映射（下一层缩进）
 *   - item              列表项
 * </pre>
 */
public final class ConfigDiff {

    private ConfigDiff() {
    }

    /**
     * 找出用户配置里缺失的叶子路径。
     *
     * <p>路径用点分隔，如 {@code system.lag_alert.tick_ms_threshold}。
     * 若某层的映射整个缺失，则以该层为路径（不再往下细分），
     * 追加时整块带过去。
     *
     * @param defaults 默认配置（解析后的树）
     * @param user     用户现有配置（解析后的树）
     * @return 缺失路径集合（保持默认配置的顺序）
     */
    public static Set<String> missingPaths(Map<String, Object> defaults, Map<String, Object> user) {
        Set<String> out = new LinkedHashSet<>();
        // 旧路径别名先归一化，否则已配置的旧键会被误判为缺失新键。
        collect(defaults, user == null ? null : normalizeAliases(user), "", out);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void collect(Map<String, Object> defaults, Map<String, Object> user,
                                String prefix, Set<String> out) {
        if (defaults == null) {
            return;
        }
        for (Map.Entry<String, Object> e : defaults.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            Object dv = e.getValue();
            Object uv = user == null ? null : user.get(e.getKey());
            if (uv == null && !(user != null && user.containsKey(e.getKey()))) {
                // 整个键都没有 → 以它为路径（整块追加）
                out.add(path);
                continue;
            }
            if (dv instanceof Map && uv instanceof Map) {
                collect((Map<String, Object>) dv, (Map<String, Object>) uv, path, out);
            }
            // 标量/列表：用户有值就不动（尊重用户的修改）
        }
    }

    /**
     * 宽松地从 YAML 文本里扫出所有**叶子键路径**。
     *
     * <p>为什么不用 {@link MiniYaml#parse}：那个解析器对缩进很严格，
     * 用户配置一旦有轻微缩进问题就抛异常 —— 那时我们仍然希望知道
     * 「哪些键已经有了」，以便**只补真正缺的**、不动用户原有内容。
     *
     * <p>本方法只判断「这行是不是 key: value」，不关心值是什么，
     * 因此对缩进不敏感；值解析不了也无所谓（只关心键的存在性）。
     *
     * @return 叶子键路径集合
     */
    public static Set<String> scanLeafPaths(String yamlText) {
        Set<String> out = new LinkedHashSet<>();
        if (yamlText == null) {
            return out;
        }
        List<String> stack = new ArrayList<>();
        List<Integer> stackIndent = new ArrayList<>();
        for (String raw : yamlText.split("\n", -1)) {
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            int indent = indentOf(raw);
            if (s.startsWith("- ") || s.equals("-")) {
                // 列表项：路径 = 父路径
                continue;
            }
            int colon = MiniYaml.indexOfKeyColon(s);
            if (colon < 0) {
                continue;
            }
            String key;
            try {
                key = MiniYaml.unquote(s.substring(0, colon).strip(), 0);
            } catch (RuntimeException e) {
                continue;
            }
            if (key.isEmpty()) {
                continue;
            }
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1) >= indent) {
                stackIndent.remove(stackIndent.size() - 1);
                stack.remove(stack.size() - 1);
            }
            String value = splitComment(s.substring(colon + 1))[0];
            if (value.isEmpty()) {
                // 可能是映射，往下钻
                stack.add(key);
                stackIndent.add(indent);
            } else {
                stack.add(key);
                out.add(String.join(".", stack));
                stack.remove(stack.size() - 1);
            }
        }
        return out;
    }

    /**
     * 找出用户配置里缺失的叶子路径（宽松版，不依赖严格解析）。
     *
     * <p>默认模板里的叶子键，凡是用户文本里扫不到的，就是缺失的。
     *
     * @param defaultYaml 默认配置模板原文
     * @param userText    用户现有配置原文
     * @return 缺失路径集合（保持默认配置的顺序）
     */
    public static Set<String> missingPathsLenient(String defaultYaml, String userText) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> userPaths = scanLeafPaths(userText);
        Set<String> defPaths = scanLeafPaths(defaultYaml);
        for (String p : defPaths) {
            if (!userPaths.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ //
    // 值缓存 + 新模板重建（换模组时迁移配置）
    // ------------------------------------------------------------------ //

    /**
     * 把旧配置与新模板合并，生成新的配置文本。
     *
     * <p><b>规则</b>：骨架 = 新模板（注释/说明/顺序都是新版的）；
     * 值 = 旧配置的值（用户改过的原样保留）；旧配置没有的键用模板默认值；
     * 旧配置多出来的键丢弃（旧版选项，新版已无意义）。
     *
     * @param templateYaml 新版默认配置模板
     * @param oldRoot      旧配置解析出的树
     * @return 合并后的配置文本
     */
    public static String mergeText(String templateYaml, Map<String, Object> oldRoot) {
        if (templateYaml == null) {
            return "";
        }
        String[] lines = templateYaml.split("\n", -1);
        List<String> out = new ArrayList<>();
        List<String> stack = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();

        int i = 0;
        while (i < lines.length) {
            String raw = lines[i];
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                out.add(raw);
                i++;
                continue;
            }
            int indent = indentOf(raw);
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                stack.remove(stack.size() - 1);
            }
            if (isListItem(raw)) {
                // 模板顶层/游离列表行（正常模板不会有）：原样保留，
                // 不能把 "- \"key\": 1" 误当成键行拆开。
                out.add(raw);
                i++;
                continue;
            }
            int colon = MiniYaml.indexOfKeyColon(s);
            if (colon < 0) {
                out.add(raw);
                i++;
                continue;
            }
            String key;
            try {
                key = MiniYaml.unquote(s.substring(0, colon).strip(), 0);
            } catch (RuntimeException e) {
                out.add(raw);
                i++;
                continue;
            }
            String value = s.substring(colon + 1).strip();
            // **先剥行内注释再判断空值**：模板里大量「key:  # 说明」写法，
            // 不剥的话 value 是注释文本（非空），键会被当成标量处理 →
            // 列表/映射分支永远走不到，用户的列表值就迁不过去（真机踩过）
            value = splitComment(value)[0];

            if (value.isEmpty()) {
                // **先不 push**：这个 key 可能是列表（下面跟 "- " 项）也可能是
                // 映射（下面跟更深的 key）。push 早了会把列表键自己算进
                // 路径 → path 变成 xxx.admin_ids.admin_ids → 查不到用户值
                // （真机踩过：admin_ids 迁不进去）。
                // 列表分支处理完直接 return 到标量路径，映射分支才 push。
                out.add(raw);
                int j = i + 1;
                while (j < lines.length
                        && (lines[j].strip().isEmpty() || lines[j].strip().startsWith("#"))) {
                    j++;
                }
                // **纯 "-" 也算列表项**：模板里大量空列表写成单独一个 "-"
                // （没有尾随空格）。只认 startsWith("- ") 会把它们当映射 →
                // 用户配置里的列表值迁不过去（真机踩过：admin_group_ids /
                // group_ids / forward_group_ids 全丢）。
                boolean isList = j < lines.length && isListItem(lines[j])
                        && indentOf(lines[j]) >= indent;
                if (!isList) {
                    // 是映射：push 进去，后续子键的路径才正确
                    stack.add(key);
                    indents.add(indent);
                    i++;
                    continue;
                }
                List<String> comments = new ArrayList<>();
                // 键行与第一项之间的注释也要保留。
                for (int c = i + 1; c < j; c++) {
                    if (lines[c].strip().startsWith("#")) {
                        comments.add(lines[c]);
                    }
                }
                List<String> items = new ArrayList<>();
                int k = j;
                // 模板里列表项通常比键深 2（admin_ids: 下面的 "- "），
                // 也允许与键同缩进。注释缩进可能更深（对齐说明）。
                int listIndent = indentOf(lines[j]);
                while (k < lines.length) {
                    String l2 = lines[k];
                    String t2 = l2.strip();
                    int ind2 = indentOf(l2);
                    if (t2.isEmpty()) {
                        // 空行可能是列表内分隔，也可能是段落结束；先跳过，
                        // 后续若不是列表内容会在下一轮 break，空行本身不输出
                        // （合并文本少一个空行无碍，丢数据才有害）。
                        k++;
                        continue;
                    }
                    if (t2.startsWith("#")) {
                        // 只收「缩进比键深」的注释：与键同级的注释是**下一个
                        // 段落**的说明（如 chat_templates 后的「# ---- 其他 ----」），
                        // 收进来会把列表拆散、后续键挂错层级（真机踩过）。
                        if (ind2 > indent) {
                            comments.add(l2);
                            k++;
                            continue;
                        }
                        break;
                    }
                    if (ind2 == listIndent && isListItem(l2)) {
                        items.add(l2);
                        k++;
                        continue;
                    }
                    if (ind2 > listIndent) {
                        // 列表项的续行：映射项的后续键（- interval: 600 下面的
                        // message: ...）、嵌套列表等。旧实现在这里 break，
                        // 续行被当成游离键行输出，轻则路径错位、重则整段
                        // 解析失败或被旧值替换后残留成孤儿行。
                        items.add(l2);
                        k++;
                        continue;
                    }
                    break;
                }
                // 列表值的路径 = 父栈 + 本键（stack 此时不含本键）
                java.util.List<String> listPath = new java.util.ArrayList<>(stack);
                listPath.add(key);
                Object oldVal = lookupWithAliasOrMissing(oldRoot, String.join(".", listPath));
                // 输出缩进沿用模板第一项的实际缩进
                int outIndent = listIndent;
                List<String> merged = null;
                if (oldVal instanceof List) {
                    if (((List<?>) oldVal).isEmpty()) {
                        // 显式空列表不能被模板占位项顶回去：改写键行本身。
                        String tail = splitComment(s.substring(colon + 1))[1];
                        out.set(out.size() - 1, " ".repeat(Math.max(0, indent))
                                + s.substring(0, colon + 1) + " []"
                                + (tail == null ? "" : "  " + tail));
                        merged = new ArrayList<>();
                    } else {
                        merged = new ArrayList<>();
                        for (Object o : (List<?>) oldVal) {
                            // 映射/嵌套列表转行内形式，键与字符串一律带引号，
                            // chat_templates 那种带冒号的键才能原样读回。
                            merged.add(" ".repeat(Math.max(0, outIndent)) + "- "
                                    + (o instanceof Map || o instanceof List
                                            ? MiniYaml.formatFlow(o) : formatScalar(o)));
                        }
                    }
                }
                out.addAll(comments);
                out.addAll(merged != null ? merged : items);
                i = k;
                continue;
            }

            String path = stack.isEmpty() ? key : String.join(".", stack) + "." + key;
            Object oldVal = lookupWithAliasOrMissing(oldRoot, path);
            if (oldVal != MISSING && !(oldVal instanceof Map) && !(oldVal instanceof List)) {
                // 显式 null 也要保留，不能被模板默认值顶回去。
                String[] parts = splitComment(value);
                String tail = parts[1] == null ? "" : " " + parts[1];
                out.add(" ".repeat(Math.max(0, indent))
                        + s.substring(0, colon + 1) + " " + formatScalar(oldVal) + tail);
            } else {
                out.add(raw);
            }
            i++;
        }
        // 回填：模板里没有的旧键（动态群名、旧版选项）、类型与模板不一致的
        // 旧值（标量 vs 段落等）在此补齐，保证合并结果不丢旧数据，
        // 而不是让上层校验一票否决、每次启动重复写 .example。
        return ensurePreserved(String.join("\n", out), oldRoot);
    }


    /**
     * 旧路径 → 新路径的别名表。
     *
     * <p>配置结构升级时键的位置可能变（例如 connector.QQ.token
     * 移到 connector.QQ.connection 下），仅靠路径匹配会把这些值判成
     * 「旧版独有」而丢掉。迁移前先按这张表把旧路径翻译成新路径。
     */
    private static final Map<String, String> PATH_ALIASES = new java.util.LinkedHashMap<>();

    static {
        // connector.QQ.* 旧结构 → 新结构（connection 层）
        PATH_ALIASES.put("connector.QQ.token", "connector.QQ.connection.token");
        PATH_ALIASES.put("connector.QQ.host", "connector.QQ.connection.host");
        PATH_ALIASES.put("connector.QQ.port", "connector.QQ.connection.port");
        PATH_ALIASES.put("connector.QQ.path", "connector.QQ.connection.path");
        PATH_ALIASES.put("connector.QQ.use_ssl", "connector.QQ.connection.use_ssl");
        PATH_ALIASES.put("connector.QQ.mode", "connector.QQ.connection.onebot.mode");
        PATH_ALIASES.put("connector.QQ.official.appid", "connector.QQ.connection.official.appid");
        PATH_ALIASES.put("connector.QQ.official.secret", "connector.QQ.connection.official.secret");
        PATH_ALIASES.put("connector.QQ.official.use_sandbox",
                "connector.QQ.connection.official.use_sandbox");
        // 前缀也兼容（旧配置 group_admin 在顶层 Kele 下）
        PATH_ALIASES.put("command_prefix", "Kele.command_prefix");
        PATH_ALIASES.put("group_admin", "Kele.group_admin");
        PATH_ALIASES.put("show_message_in_console", "Kele.show_message_in_console");
    }

    /** 「路径不存在」哨兵（与显式 null 区分）。 */
    private static final Object MISSING = new Object();

    /**
     * 带别名回退的取值：先按路径直接找，找不到再试别名表。
     */
    public static Object lookupWithAlias(Map<String, Object> oldRoot, String newPath) {
        Object v = lookupWithAliasOrMissing(oldRoot, newPath);
        return v == MISSING ? null : v;
    }

    private static Object lookupWithAliasOrMissing(Map<String, Object> oldRoot, String newPath) {
        Object v = lookupOrMissing(oldRoot, newPath);
        if (v != MISSING) {
            return v;
        }
        for (Map.Entry<String, String> e : PATH_ALIASES.entrySet()) {
            if (e.getValue().equals(newPath)) {
                v = lookupOrMissing(oldRoot, e.getKey());
                if (v != MISSING) {
                    return v;
                }
            }
        }
        // 通用兜底：newPath 以别名目标为前缀时，把前缀换回旧前缀再找
        for (Map.Entry<String, String> e : PATH_ALIASES.entrySet()) {
            String np = e.getValue();
            if (newPath.startsWith(np + ".")) {
                String rest = newPath.substring(np.length() + 1);
                v = lookupOrMissing(oldRoot, e.getKey() + "." + rest);
                if (v != MISSING) {
                    return v;
                }
            }
        }
        return MISSING;
    }

    private static Object lookupOrMissing(Map<String, Object> root, String path) {
        if (root == null || path == null || path.isEmpty()) {
            return MISSING;
        }
        Object cur = root;
        for (String part : path.split("\\.", -1)) {
            if (!(cur instanceof Map) || !((Map<?, ?>) cur).containsKey(part)) {
                return MISSING;
            }
            cur = ((Map<?, ?>) cur).get(part);
        }
        return cur;
    }

    /**
     * 把旧配置按别名表归一化到新路径（深拷贝，不动原树）。
     *
     * <p>迁移校验必须先做这一步：旧键 {@code connector.QQ.token} 的值
     * 合并后落在 {@code connector.QQ.connection.token}，若拿原树直接校验，
     * 会误判「旧值丢失」而每次启动都拒绝迁移、重复写 .example。
     * 新旧两处都有且值不同时保留两处（不静默丢弃任何一份）。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> normalizeAliases(Map<String, Object> oldRoot) {
        if (oldRoot == null) {
            return new java.util.LinkedHashMap<>();
        }
        Map<String, Object> copy = (Map<String, Object>) deepCopy(oldRoot);
        for (Map.Entry<String, String> e : PATH_ALIASES.entrySet()) {
            Object source = lookupOrMissing(copy, e.getKey());
            if (source == MISSING) {
                continue;
            }
            Object target = lookupOrMissing(copy, e.getValue());
            if (target == MISSING) {
                setPath(copy, e.getValue(), deepCopy(source));
                removePath(copy, e.getKey());
            } else if (valuesEqual(source, target)) {
                removePath(copy, e.getKey());
            }
            // 两处都有且不同：都保留，合并回填会把旧键也写回，不丢数据。
        }
        return copy;
    }

    private static Object deepCopy(Object v) {
        if (v instanceof Map) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                out.put(String.valueOf(e.getKey()), deepCopy(e.getValue()));
            }
            return out;
        }
        if (v instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object o : (List<?>) v) {
                out.add(deepCopy(o));
            }
            return out;
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    private static void setPath(Map<String, Object> root, String path, Object value) {
        String[] parts = path.split("\\.", -1);
        Map<String, Object> cur = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new java.util.LinkedHashMap<String, Object>();
                cur.put(parts[i], next);
            }
            cur = (Map<String, Object>) next;
        }
        cur.put(parts[parts.length - 1], value);
    }

    /** 删除路径，并清掉因此变空的祖先段（仅限别名搬移留下的空壳）。 */
    private static void removePath(Map<String, Object> root, String path) {
        String[] parts = path.split("\\.", -1);
        List<Map<String, Object>> chain = new ArrayList<>();
        Map<String, Object> cur = root;
        chain.add(cur);
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map)) {
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> nextMap = (Map<String, Object>) next;
            cur = nextMap;
            chain.add(cur);
        }
        cur.remove(parts[parts.length - 1]);
        for (int i = chain.size() - 1; i > 0; i--) {
            if (chain.get(i).isEmpty()) {
                chain.get(i - 1).remove(parts[i - 1]);
            } else {
                break;
            }
        }
    }

    /**
     * 语义相等：Map/List 递归，数字按数值比较（Integer 1 与 Long 1 相等，
     * 否则程序内 set 的 Integer 保存后回读成 Long 会被误判不一致）。
     */
    public static boolean valuesEqual(Object a, Object b) {
        if (a instanceof Map && b instanceof Map) {
            Map<?, ?> ma = (Map<?, ?>) a;
            Map<?, ?> mb = (Map<?, ?>) b;
            if (ma.size() != mb.size()) {
                return false;
            }
            for (Map.Entry<?, ?> e : ma.entrySet()) {
                if (!mb.containsKey(e.getKey())
                        || !valuesEqual(e.getValue(), mb.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof List && b instanceof List) {
            List<?> la = (List<?>) a;
            List<?> lb = (List<?>) b;
            if (la.size() != lb.size()) {
                return false;
            }
            for (int i = 0; i < la.size(); i++) {
                if (!valuesEqual(la.get(i), lb.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof Number && b instanceof Number) {
            double da = ((Number) a).doubleValue();
            double db = ((Number) b).doubleValue();
            if (Double.isNaN(da) && Double.isNaN(db)) {
                return true;
            }
            try {
                return new java.math.BigDecimal(a.toString())
                        .compareTo(new java.math.BigDecimal(b.toString())) == 0;
            } catch (NumberFormatException e) {
                return da == db;
            }
        }
        return java.util.Objects.equals(a, b);
    }

    /**
     * 该行是否是列表项。
     *
     * <p>模板里列表项有两种写法：{@code - xxx}（有内容）和单独的
     * {@code -}（空项，用于提示用户填）。两种都要认。
     */
    private static boolean isListItem(String line) {
        String s = line.strip();
        return s.equals("-") || s.startsWith("- ");
    }

    /** 按点分隔路径在树里取值；取不到返回 null。 */
    @SuppressWarnings("unchecked")
    public static Object lookup(Map<String, Object> root, String path) {
        if (root == null || path == null || path.isEmpty()) {
            return null;
        }
        Object cur = root;
        for (String part : path.split("\\.")) {
            if (!(cur instanceof Map)) {
                return null;
            }
            cur = ((Map<String, Object>) cur).get(part);
        }
        return cur;
    }

    /** 拆出行内注释：{@code value # 注释} → {@code [value, "# 注释"]}。 */
    public static String[] splitComment(String value) {
        String stripped = MiniYaml.stripComment(value);
        if (stripped.length() == value.length()) {
            return new String[]{value.strip(), null};
        }
        return new String[]{stripped.strip(), value.substring(stripped.length()).strip()};
    }

    /**
     * 合并后回填旧数据：凡旧树里有、合并文本里缺失或不一致的路径，
     * 逐个就地替换（editLeaf）或插入到父段下（insertMissing），
     * 其余行与注释原样保留。别名旧键若已等值落在新路径则不重复写回。
     */
    private static String ensurePreserved(String text, Map<String, Object> oldRoot) {
        if (oldRoot == null || oldRoot.isEmpty()) {
            return text;
        }
        String current = text;
        for (int guard = 0; guard < 64; guard++) {
            Map<String, Object> checked;
            try {
                checked = MiniYaml.parse(current);
            } catch (RuntimeException e) {
                return current; // 解析不了就原样返回，交给上层校验拦截
            }
            List<String> diffs = new ArrayList<>();
            collectDiffs(oldRoot, checked, "", checked, diffs);
            if (diffs.isEmpty()) {
                return current;
            }
            boolean progressed = false;
            for (String path : diffs) {
                Object want = lookupOrMissing(oldRoot, path);
                if (want == MISSING) {
                    continue;
                }
                Map<String, Object> now;
                try {
                    now = MiniYaml.parse(current);
                } catch (RuntimeException e) {
                    return current;
                }
                Object have = lookupOrMissing(now, path);
                if (have != MISSING && valuesEqual(want, have)) {
                    continue;
                }
                try {
                    current = have == MISSING
                            ? insertMissing(current, path, want, now)
                            : editLeaf(current, path, want);
                    progressed = true;
                } catch (RuntimeException e) {
                    return current;
                }
            }
            if (!progressed) {
                return current;
            }
        }
        return current;
    }

    private static void collectDiffs(Object oldV, Object newV, String path,
                                     Map<String, Object> checkedRoot, List<String> out) {
        if (oldV instanceof Map && newV instanceof Map) {
            Map<?, ?> oldMap = (Map<?, ?>) oldV;
            Map<?, ?> newMap = (Map<?, ?>) newV;
            if (oldMap.isEmpty()) {
                if (!newMap.isEmpty()) {
                    out.add(path);
                }
                return;
            }
            for (Map.Entry<?, ?> e : oldMap.entrySet()) {
                String child = path.isEmpty() ? String.valueOf(e.getKey())
                        : path + "." + e.getKey();
                Object childNew = newMap.containsKey(e.getKey())
                        ? newMap.get(e.getKey()) : MISSING;
                if (childNew == MISSING) {
                    if (!aliasCovered(child, e.getValue(), checkedRoot)) {
                        out.add(child);
                    }
                } else {
                    collectDiffs(e.getValue(), childNew, child, checkedRoot, out);
                }
            }
            return;
        }
        if (!valuesEqual(oldV, newV)) {
            out.add(path);
        }
    }

    /** 旧路径的值是否已等值落在别名新路径（是则不必把旧键写回）。 */
    private static boolean aliasCovered(String path, Object value,
                                        Map<String, Object> checkedRoot) {
        String target = PATH_ALIASES.get(path);
        if (target != null) {
            Object landed = lookupOrMissing(checkedRoot, target);
            return landed != MISSING && valuesEqual(value, landed);
        }
        if (value instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) value;
            if (m.isEmpty()) {
                // 别名搬移留下的空壳段不必写回；其它空段要保留。
                for (String source : PATH_ALIASES.keySet()) {
                    if (source.startsWith(path + ".")) {
                        return true;
                    }
                }
                return false;
            }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!aliasCovered(path + "." + e.getKey(), e.getValue(), checkedRoot)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /** 一行对应的配置路径（null = 注释/空行/列表项）。 */
    private record LineInfo(String path, int indent, int colon) {
    }

    private static List<LineInfo> lineInfos(List<String> lines) {
        List<LineInfo> out = new ArrayList<>();
        List<String> stack = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();
        for (String raw : lines) {
            String body = raw.strip();
            if (body.isEmpty() || body.startsWith("#") || isListItem(raw)) {
                out.add(null);
                continue;
            }
            int colon = MiniYaml.indexOfKeyColon(body);
            if (colon < 0) {
                out.add(null);
                continue;
            }
            String key;
            try {
                key = MiniYaml.unquote(body.substring(0, colon).strip(), 0);
            } catch (RuntimeException e) {
                out.add(null);
                continue;
            }
            int indent = indentOf(raw);
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                stack.remove(stack.size() - 1);
            }
            String path = stack.isEmpty() ? key : String.join(".", stack) + "." + key;
            // colon 换算成 raw 中的位置（body 是 strip 后的）
            int rawColon = raw.indexOf(body) + colon;
            out.add(new LineInfo(path, indent, rawColon));
            String value = splitComment(body.substring(colon + 1))[0];
            if (value.isEmpty()) {
                stack.add(key);
                indents.add(indent);
            }
        }
        return out;
    }

    /** 把缺失路径插入到最近的已有父段下（父段不存在则逐级新建到顶层）。 */
    private static String insertMissing(String text, String path, Object value,
                                        Map<String, Object> checked) {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(text.split("\\r?\\n", -1)));
        String[] parts = path.split("\\.", -1);
        // 找最长的、已存在且为 Map 的祖先
        int ancestorLen = 0;
        for (int len = parts.length - 1; len >= 1; len--) {
            String ancestor = String.join(".", java.util.Arrays.copyOf(parts, len));
            Object av = lookupOrMissing(checked, ancestor);
            if (av instanceof Map) {
                ancestorLen = len;
                break;
            }
        }
        // 渲染要插入的子树（祖先之下的部分）
        Object subtree = value;
        for (int i = parts.length - 1; i >= ancestorLen; i--) {
            Map<String, Object> wrap = new java.util.LinkedHashMap<>();
            wrap.put(parts[i], subtree);
            subtree = wrap;
        }
        @SuppressWarnings("unchecked")
        String rendered = MiniYaml.dump((Map<String, Object>) subtree);
        List<String> block = new ArrayList<>();
        for (String l : rendered.split("\n", -1)) {
            if (!l.isEmpty()) {
                block.add(l);
            }
        }
        if (ancestorLen == 0) {
            // 顶层追加（去掉尾部空行后追加，保留一个结尾换行）
            while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
                lines.remove(lines.size() - 1);
            }
            lines.addAll(block);
            lines.add("");
            return String.join(newline, lines);
        }
        String ancestorPath = String.join(".", java.util.Arrays.copyOf(parts, ancestorLen));
        List<LineInfo> infos = lineInfos(lines);
        for (int i = 0; i < lines.size(); i++) {
            LineInfo info = infos.get(i);
            if (info == null || !info.path().equals(ancestorPath)) {
                continue;
            }
            String raw = lines.get(i);
            String body = raw.strip();
            int colon = MiniYaml.indexOfKeyColon(body);
            String existingValue = colon < 0 ? ""
                    : splitComment(body.substring(colon + 1))[0];
            if (!existingValue.isEmpty()) {
                // 父段写成行内形式（key: {}）：展开成块形式再插入子键。
                String tail = splitComment(body.substring(colon + 1))[1];
                lines.set(i, raw.substring(0, info.colon() + 1)
                        + (tail == null ? "" : "  " + tail));
            }
            String pad = " ".repeat(info.indent() + 2);
            List<String> indented = new ArrayList<>();
            for (String l : block) {
                indented.add(pad + l);
            }
            lines.addAll(i + 1, indented);
            return String.join(newline, lines);
        }
        // 找不到父段行（理论上不该发生）：退回顶层追加，宁可重复段也不丢值，
        // 上层回读校验会发现问题并保留原文件。
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        lines.addAll(block);
        lines.add("");
        return String.join(newline, lines);
    }

    /** 仅替换指定路径的值，保留其余行、行内注释及换行风格。 */
    static String editLeaf(String yaml, String path, Object next) {
        String newline = yaml.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(yaml.split("\\r?\\n", -1)));
        List<LineInfo> infos = lineInfos(lines);
        for (int i = 0; i < lines.size(); i++) {
            LineInfo info = infos.get(i);
            if (info == null || !info.path().equals(path)) {
                continue;
            }
            String raw = lines.get(i);
            String comment = splitComment(raw.substring(info.colon() + 1))[1];
            String value = next instanceof Map || next instanceof List
                    ? MiniYaml.formatFlow(next) : formatScalar(next);
            // 删除旧值的子行（列表项/子键/续行），保留其中的注释行；
            // 旧实现只删列表项，映射子键会残留成孤儿行。
            for (int j = i + 1; j < lines.size();) {
                String row = lines.get(j);
                if (row.isBlank() || row.strip().startsWith("#")) {
                    j++;
                    continue;
                }
                if (indentOf(row) <= info.indent()) {
                    break;
                }
                lines.remove(j);
            }
            lines.set(i, raw.substring(0, info.colon() + 1) + " " + value
                    + (comment == null ? "" : "  " + comment));
            return String.join(newline, lines);
        }
        throw new IllegalArgumentException("未找到可独立编辑的配置行: " + path);
    }

    /** 标量转回 YAML 文本（字符串按需加引号，往返不改类型）。 */
    public static String formatScalar(Object o) {
        return MiniYaml.formatScalar(o);
    }

    /**
     * Map 转内联形式（YAML flow 映射）。
     *
     * <p>键与字符串一律带引号：chat_templates 的键本身含冒号与花括号
     * （如 {@code "({display_name}) {sender}: "}），不带引号写回后
     * 解析结果完全变样，迁移校验因此一票否决。
     */
    public static String inlineJson(Map<?, ?> m) {
        return MiniYaml.formatFlow(m);
    }

    /**
     * 从默认模板文本中提取缺失项对应的 YAML 片段（含其上方注释）。
     *
     * @param defaultYaml 默认配置模板原文
     * @param missing     缺失路径集合
     * @return 可直接追加到用户配置末尾的文本；无缺失时返回空串
     */
    public static String renderBlock(String defaultYaml, Set<String> missing) {
        if (missing == null || missing.isEmpty() || defaultYaml == null) {
            return "";
        }
        String[] lines = defaultYaml.split("\n", -1);
        boolean[] take = new boolean[lines.length];

        // 逐行解析出该行对应的配置路径
        List<int[]> pathOf = new ArrayList<>();   // {lineIndex, depth}
        List<String> paths = new ArrayList<>();
        parsePaths(lines, paths, pathOf);

        for (int i = 0; i < paths.size(); i++) {
            String path = paths.get(i);
            if (path == null || !missing.contains(path)) {
                continue;
            }
            // 往上并入紧邻的注释行（属于同一块的说明）
            int start = i;
            while (start - 1 >= 0 && isCommentOrBlank(lines[start - 1])
                    && !belongsToOther(paths, pathOf, start - 1, path)) {
                start--;
            }
            // 往下带上缩进更深的子行（整个子树）
            int end = i;
            int myDepth = pathOf.get(i)[1];
            for (int j = i + 1; j < paths.size(); j++) {
                if (paths.get(j) == null) {
                    continue;
                }
                if (pathOf.get(j)[1] > myDepth) {
                    end = j;
                } else {
                    break;
                }
            }
            for (int k = start; k <= end && k < lines.length; k++) {
                take[k] = true;
            }
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (take[i]) {
                sb.append(lines[i]).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * 判断某行的注释是否属于目标路径的说明块。
     *
     * <p>规则：注释本身没有路径，靠它下面第一个有路径的行归属。
     * 若下一个有路径的行就是目标路径（或其后代），则算它的。
     */
    private static boolean belongsToOther(List<String> paths, List<int[]> pathOf,
                                          int commentLine, String targetPath) {
        for (int j = commentLine + 1; j < paths.size(); j++) {
            if (paths.get(j) == null) {
                continue;
            }
            return !paths.get(j).equals(targetPath)
                    && !paths.get(j).startsWith(targetPath + ".");
        }
        return false;
    }

    private static boolean isCommentOrBlank(String line) {
        String s = line.trim();
        return s.isEmpty() || s.startsWith("#");
    }

    /**
     * 解析每行对应的配置路径与缩进深度。
     *
     * <p>简化 YAML 解析，够用即可：只处理本项目默认模板的格式。
     *
     * @param paths  每行的路径（null 表示该行无路径，如注释/空行）
     * @param pathOf 每行的 {行在 paths 中的下标, 缩进深度}
     */
    private static void parsePaths(String[] lines, List<String> paths, List<int[]> pathOf) {
        List<String> stack = new ArrayList<>();      // 各层 key
        List<Integer> stackIndent = new ArrayList<>();// 各层缩进
        for (String raw : lines) {
            String s = raw.trim();
            int indent = indentOf(raw);
            if (s.isEmpty() || s.startsWith("#")) {
                paths.add(null);
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            if (isListItem(raw)) {
                // 列表项：路径 = 父路径
                paths.add(join(stack));
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            int colon = MiniYaml.indexOfKeyColon(s);
            if (colon < 0) {
                paths.add(null);
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            String key;
            try {
                key = MiniYaml.unquote(s.substring(0, colon).trim(), 0);
            } catch (RuntimeException e) {
                paths.add(null);
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            String value = splitComment(s.substring(colon + 1))[0];
            // 弹出更深/同层的栈帧
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1) >= indent) {
                stackIndent.remove(stackIndent.size() - 1);
                stack.remove(stack.size() - 1);
            }
            // 本行路径包含键本身（旧实现叶子行只记父路径，renderBlock
            // 永远匹配不到缺失的叶子项）。
            String full = stack.isEmpty() ? key : String.join(".", stack) + "." + key;
            if (value.isEmpty()) {
                // 是映射/列表段，往下钻
                stack.add(key);
                stackIndent.add(indent);
            }
            paths.add(full);
            pathOf.add(new int[]{paths.size() - 1, indent});
        }
    }

    private static String join(List<String> stack) {
        if (stack.isEmpty()) {
            return null;
        }
        return String.join(".", stack);
    }

    private static int indentOf(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
    }
}
