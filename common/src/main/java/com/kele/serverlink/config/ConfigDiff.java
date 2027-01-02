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
        collect(defaults, user, "", out);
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
            int colon = s.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String key = s.substring(0, colon).strip();
            if (key.isEmpty()) {
                continue;
            }
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1) >= indent) {
                stackIndent.remove(stackIndent.size() - 1);
                stack.remove(stack.size() - 1);
            }
            String value = s.substring(colon + 1).strip();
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
            int colon = s.indexOf(':');
            if (colon < 0) {
                out.add(raw);
                i++;
                continue;
            }
            String key = s.substring(0, colon).strip();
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
                boolean isList = j < lines.length && isListItem(lines[j]);
                if (!isList) {
                    // 是映射：push 进去，后续子键的路径才正确
                    stack.add(key);
                    indents.add(indent);
                    i++;
                    continue;
                }
                List<String> comments = new ArrayList<>();
                List<String> items = new ArrayList<>();
                int k = j;
                // 模板里列表项通常比键深 2（admin_ids: 下面的 "- "），
                // 注释缩进可能更深（对齐说明）。按「比键深」收集，而不是
                // 「与键同缩进」—— 否则列表项永远收不到（真机踩过）。
                int listIndent = -1;
                while (k < lines.length) {
                    String l2 = lines[k];
                    String t2 = l2.strip();
                    int ind2 = indentOf(l2);
                    if (t2.isEmpty()) {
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
                    if (ind2 > indent && isListItem(l2)) {
                        if (listIndent < 0) {
                            listIndent = ind2;
                        }
                        items.add(l2);
                        k++;
                        continue;
                    }
                    break;
                }
                // 列表值的路径 = 父栈 + 本键（stack 此时不含本键）
                java.util.List<String> listPath = new java.util.ArrayList<>(stack);
                listPath.add(key);
                Object oldVal = lookupWithAlias(oldRoot, String.join(".", listPath));
                // stack 此时不含本键，路径正确
                // 输出缩进沿用模板第一项的实际缩进（items 空则退回键缩进+2）
                int outIndent = items.isEmpty() ? indent + 2 : indentOf(items.get(0));
                List<String> merged = null;
                if (oldVal instanceof List && !((List<?>) oldVal).isEmpty()) {
                    merged = new ArrayList<>();
                    boolean simple = true;
                    for (Object o : (List<?>) oldVal) {
                        if (o instanceof Map) {
                            // 列表-of-映射（如 announce.items）：转成内联 JSON，
                            // MiniYaml 能解析回 Map，值不丢
                            merged.add(" ".repeat(Math.max(0, outIndent))
                                    + "- " + inlineJson((Map<?, ?>) o));
                        } else if (o instanceof List) {
                            simple = false;
                            break;
                        } else {
                            merged.add(" ".repeat(Math.max(0, outIndent)) + "- " + formatScalar(o));
                        }
                    }
                    if (!simple) {
                        merged = null;
                    }
                }
                out.addAll(comments);
                out.addAll(merged != null ? merged : items);
                i = k;
                continue;
            }

            String path = stack.isEmpty() ? key : String.join(".", stack) + "." + key;
            Object oldVal = lookupWithAlias(oldRoot, path);
            if (oldVal != null && !(oldVal instanceof Map) && !(oldVal instanceof List)) {
                String[] parts = splitComment(value);
                String tail = parts[1] == null ? "" : " " + parts[1];
                out.add(" ".repeat(Math.max(0, indent)) + key + ": " + formatScalar(oldVal) + tail);
            } else {
                out.add(raw);
            }
            i++;
        }
        return String.join("\n", out);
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

    /**
     * 带别名回退的取值：先按路径直接找，找不到再试别名表。
     */
    public static Object lookupWithAlias(Map<String, Object> oldRoot, String newPath) {
        Object v = lookup(oldRoot, newPath);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, String> e : PATH_ALIASES.entrySet()) {
            if (e.getValue().equals(newPath)) {
                v = lookup(oldRoot, e.getKey());
                if (v != null) {
                    return v;
                }
            }
        }
        // 通用兜底：newPath 以别名目标为前缀时，把前缀换回旧前缀再找
        for (Map.Entry<String, String> e : PATH_ALIASES.entrySet()) {
            String np = e.getValue();
            if (newPath.startsWith(np + ".")) {
                String rest = newPath.substring(np.length() + 1);
                v = lookup(oldRoot, e.getKey() + "." + rest);
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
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
        boolean inSingle = false;
        boolean inDouble = false;
        for (int k = 0; k < value.length(); k++) {
            char c = value.charAt(k);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble) {
                if (k == 0 || Character.isWhitespace(value.charAt(k - 1))) {
                    return new String[]{value.substring(0, k).strip(), value.substring(k).strip()};
                }
            }
        }
        return new String[]{value.strip(), null};
    }

    /** 仅替换菜单选中的标量或简单列表，保留其余行、行内注释及换行风格。 */
    static String editLeaf(String yaml, String path, Object next) {
        String newline = yaml.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(yaml.split("\\r?\\n", -1)));
        List<String> keys = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i), body = raw.strip();
            int colon = raw.indexOf(':');
            if (body.startsWith("#") || body.startsWith("-") || colon < 0) continue;
            int indent = indentOf(raw);
            while (!levels.isEmpty() && levels.get(levels.size()-1) >= indent) {
                levels.remove(levels.size()-1);
                keys.remove(keys.size()-1);
            }
            String key = raw.substring(0, colon).strip();
            if (key.length() >= 2 && ((key.startsWith("\"") && key.endsWith("\""))
                    || (key.startsWith("'") && key.endsWith("'")))) key = key.substring(1, key.length()-1);
            keys.add(key);
            levels.add(indent);
            if (!path.equals(String.join(".", keys))) continue;
            String comment = splitComment(raw.substring(colon+1))[1];
            String value;
            if (next instanceof List<?> list) {
                value = list.stream().map(ConfigDiff::menuScalar)
                        .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
                for (int j=i+1; j<lines.size();) {
                    String row = lines.get(j);
                    if (row.isBlank() || row.strip().startsWith("#")) { j++; continue; }
                    if (indentOf(row) <= indent || !isListItem(row)) break;
                    String note = splitComment(row)[1];
                    if (note == null) lines.remove(j);
                    else lines.set(j++, " ".repeat(indentOf(row)) + note);
                }
            } else value = menuScalar(next);
            lines.set(i, raw.substring(0, colon+1) + " " + value + (comment == null ? "" : "  " + comment));
            return String.join(newline, lines);
        }
        throw new IllegalArgumentException("未找到可独立编辑的配置行");
    }

    private static String menuScalar(Object value) {
        if (!(value instanceof String s)) return formatScalar(value);
        if (!s.contains("'")) return "'" + s + "'";
        if (!s.contains("\"") && !s.contains("\\")) return "\"" + s + "\"";
        throw new IllegalArgumentException("请在配置文件中编辑复杂引号");
    }

    /** 标量转回 YAML 文本。 */
    public static String formatScalar(Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof Boolean) {
            return ((Boolean) o) ? "true" : "false";
        }
        if (o instanceof Number) {
            return String.valueOf(o);
        }
        String s = String.valueOf(o);
        if (s.isEmpty()) {
            return "\"\"";
        }
        // 群号、投票关键词等字符串不能在保存再读取后变成数字或布尔值。
        if (s.matches("(?i:true|false|yes|no|on|off|null|~|[-+]?\\d+|[-+]?\\d*\\.\\d+([eE][-+]?\\d+)?)")) {
            return "\"" + s + "\"";
        }
        if (s.contains(":") || s.contains("#") || s.contains("\n")
                || s.startsWith(" ") || s.endsWith(" ")
                || s.equals("true") || s.equals("false") || s.equals("null")) {
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        return s;
    }

    /**
     * Map 转内联 JSON（YAML 兼容的 flow 映射）。
     *
     * <p>用于列表-of-映射（如 {@code announce.items}）：迁移时用户自定义的
     * 条目转成 {@code - {interval: 600, message: "xx"}} 这种单行形式，
     * 值不会丢，MiniYaml 也能解析回 Map。
     */
    public static String inlineJson(Map<?, ?> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(e.getKey()).append(": ");
            Object v = e.getValue();
            if (v instanceof Map) {
                sb.append(inlineJson((Map<?, ?>) v));
            } else if (v instanceof List) {
                sb.append("[");
                boolean f2 = true;
                for (Object o : (List<?>) v) {
                    if (!f2) {
                        sb.append(", ");
                    }
                    f2 = false;
                    sb.append(o instanceof Map ? inlineJson((Map<?, ?>) o) : formatScalar(o));
                }
                sb.append("]");
            } else {
                sb.append(formatScalar(v));
            }
        }
        return sb.append("}").toString();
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
        List<Integer> lineIdx = new ArrayList<>();    // paths 的下标
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                paths.add(null);
                pathOf.add(new int[]{paths.size() - 1, indentOf(raw)});
                continue;
            }
            int indent = indentOf(raw);
            if (s.startsWith("- ")) {
                // 列表项：路径 = 父路径
                paths.add(join(stack));
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            int colon = s.indexOf(':');
            if (colon < 0) {
                paths.add(null);
                pathOf.add(new int[]{paths.size() - 1, indent});
                continue;
            }
            String key = s.substring(0, colon).trim();
            String value = s.substring(colon + 1).trim();
            // 弹出更深/同层的栈帧
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1) >= indent) {
                stackIndent.remove(stackIndent.size() - 1);
                stack.remove(stack.size() - 1);
            }
            if (value.isEmpty()) {
                // 是映射，往下钻
                stack.add(key);
                stackIndent.add(indent);
            }
            paths.add(join(stack));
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
