package com.kele.serverlink.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量 YAML 子集解析器 / 生成器。
 *
 * <p>为什么自己写
 * <p>------------
 * Minecraft 运行时**不自带** YAML 库（只带 Gson 与 Netty），而本 mod 又不想
 * 为了读一个配置文件就打包一个第三方 jar（面板服上多一个 jar 多一份风险）。
 * 因此这里实现一个够用的 YAML 子集：
 *
 * <ul>
 *   <li>嵌套映射（缩进）</li>
 *   <li>行内列表 {@code [a, b, c]}</li>
 *   <li>块列表（{@code - item}）</li>
 *   <li>标量：字符串 / 整数 / 浮点 / 布尔 / null</li>
 *   <li>注释（{@code #}）与空行</li>
 * </ul>
 *
 * <p>刻意**不支持**的：锚点、别名、多行块标量（{@code |} / {@code >}）、
 * 复杂键。配置文件里用不到，缺了就在 {@link YamlConfig} 里明确报错，
 * 而不是悄悄解析错。
 */
public final class MiniYaml {

    private MiniYaml() {
    }

    /** 解析失败时抛出，带行号便于用户定位。 */
    public static class YamlException extends RuntimeException {
        private final int line;

        public YamlException(int line, String message) {
            super("配置第 " + line + " 行: " + message);
            this.line = line;
        }

        public int getLine() {
            return line;
        }
    }

    // ------------------------------------------------------------------ //
    // 解析
    // ------------------------------------------------------------------ //

    /**
     * 解析 YAML 文本为嵌套 Map / List / 标量。
     *
     * @param text YAML 文本
     * @return 顶层映射（空文档返回空 Map）
     */
    public static Map<String, Object> parse(String text) {
        List<String> lines = new java.util.ArrayList<>();
        int lineNo = 0;
        for (String raw : (text == null ? "" : text).split("\n", -1)) {
            lineNo++;
            String noTab = raw.replace("\t", "    ");
            // 剥注释的结果必须真正用上 —— 之前这里把 stripComment 的返回值
            // 丢掉、仍然存原行，导致「type: onebot # 注释」解析成
            // 「official        # onebot | official」，所有行内注释全残留。
            String stripped = stripComment(noTab).stripTrailing();
            if (stripped.isBlank() || stripped.strip().equals("---")) {
                continue;
            }
            lines.add(stripped);
        }
        Cursor cursor = new Cursor(lines);
        Object value = parseBlock(cursor, 0);
        if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            return map;
        }
        return new LinkedHashMap<>();
    }

    /** 行注释剥离：只处理不在引号内的 {@code #}。 */
    private static String stripComment(String line) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble) {
                // 必须是行首或前面是空白才算注释（避免 URL 里的 # 被截断）
                if (i == 0 || Character.isWhitespace(line.charAt(i - 1))) {
                    return line.substring(0, i);
                }
            }
        }
        return line;
    }

    private static final class Cursor {
        private final List<String> lines;
        private int pos;

        Cursor(List<String> lines) {
            this.lines = lines;
        }

        boolean hasNext() {
            return pos < lines.size();
        }

        String peek() {
            return lines.get(pos);
        }

        String next() {
            return lines.get(pos++);
        }

        int lineNo() {
            return pos; // 1-based 近似，够用于报错
        }
    }

    /** 解析一个缩进块（映射或列表）。 */
    private static Object parseBlock(Cursor cursor, int indent) {
        if (!cursor.hasNext()) {
            return new LinkedHashMap<String, Object>();
        }
        String first = cursor.peek();
        int firstIndent = indentOf(first);
        if (firstIndent < indent) {
            return new LinkedHashMap<String, Object>();
        }
        if (first.strip().startsWith("- ") || first.strip().equals("-")) {
            return parseList(cursor, firstIndent);
        }
        return parseMap(cursor, firstIndent);
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static List<Object> parseList(Cursor cursor, int indent) {
        List<Object> list = new ArrayList<>();
        while (cursor.hasNext()) {
            String line = cursor.peek();
            int cur = indentOf(line);
            if (cur < indent) {
                break;
            }
            String body = line.strip();
            if (!body.startsWith("-")) {
                break;
            }
            cursor.next();
            String rest = body.equals("-") ? "" : body.substring(1).strip();
            if (rest.isEmpty()) {
                // 空占位项（"- " 后无内容）：配置里常见于「预留空位」。
                // 不能塞一个空 Map 进列表 —— 上层 String.valueOf 会把它变成
                // 字面量 "{}"，凭空造出一个名为 "{}" 的目标群/目标用户
                // （真机日志：消息未送达群 {}）。跳过。
                Object nested = parseBlock(cursor, indent + 1);
                boolean hasContent = false;
                if (nested instanceof Map) {
                    hasContent = !((Map<?, ?>) nested).isEmpty();
                } else if (nested instanceof List) {
                    hasContent = !((List<?>) nested).isEmpty();
                } else if (nested != null) {
                    hasContent = true;
                }
                if (hasContent) {
                    list.add(nested);
                }
            } else if (rest.contains(":") && !isFlowMap(rest)) {
                // "- key: value" —— 列表项本身是一个映射
                int colon = indexOfKeyColon(rest);
                if (colon < 0) {
                    // 含冒号但不是 key:value（如 "- http://x"、"- \"a:b\""），
                    // 不能 substring(0,-1) 崩溃，按普通标量列表项处理。
                    list.add(parseScalar(rest));
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                String key = rest.substring(0, colon).strip();
                String value = rest.substring(colon + 1).strip();
                item.put(unquote(key), value.isEmpty() ? parseBlock(cursor, indent + 2) : parseScalar(value));
                // 同缩进的后续键属于同一个列表项
                while (cursor.hasNext()) {
                    String peek = cursor.peek();
                    int peekIndent = indentOf(peek);
                    if (peekIndent <= indent || peek.strip().startsWith("-")) {
                        break;
                    }
                    int c2 = indexOfKeyColon(peek.strip());
                    if (c2 < 0) {
                        break;
                    }
                    cursor.next();
                    String k2 = peek.strip().substring(0, c2).strip();
                    String v2 = peek.strip().substring(c2 + 1).strip();
                    item.put(unquote(k2), v2.isEmpty() ? parseBlock(cursor, peekIndent + 1) : parseScalar(v2));
                }
                list.add(item);
            } else {
                list.add(parseScalar(rest));
            }
        }
        return list;
    }

    private static boolean isFlowMap(String s) {
        return s.startsWith("{") && s.endsWith("}");
    }

    private static Map<String, Object> parseMap(Cursor cursor, int indent) {
        Map<String, Object> map = new LinkedHashMap<>();
        while (cursor.hasNext()) {
            String line = cursor.peek();
            int cur = indentOf(line);
            if (cur < indent) {
                break;
            }
            if (cur > indent) {
                throw new YamlException(cursor.lineNo(), "缩进异常（比上一行更深），请检查格式");
            }
            String body = line.strip();
            if (body.startsWith("- ")) {
                break;
            }
            int colon = indexOfKeyColon(body);
            if (colon < 0) {
                throw new YamlException(cursor.lineNo(), "无法解析的行: " + body);
            }
            cursor.next();
            String key = unquote(body.substring(0, colon).strip());
            String value = body.substring(colon + 1).strip();
            if (value.isEmpty()) {
                // 值在下一层（映射或列表）；也可能就是空
                Object child = parseBlock(cursor, indent + 1);
                map.put(key, child);
            } else {
                map.put(key, parseScalar(value));
            }
        }
        return map;
    }

    /**
     * 找「键: 值」里的冒号位置。
     *
     * <p>不能直接用 {@code indexOf(':')}：值里可能含冒号（如
     * {@code url: http://x}），而键里不会。规则：跳过引号内内容，
     * 找**第一个**后跟空白或行尾的冒号。
     */
    private static int indexOfKeyColon(String s) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == ':' && !inSingle && !inDouble) {
                if (i == s.length() - 1 || Character.isWhitespace(s.charAt(i + 1))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String unquote(String s) {
        if (s.length() >= 2) {
            char a = s.charAt(0);
            char b = s.charAt(s.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
                return s.substring(1, s.length() - 1);
            }
        }
        return s;
    }

    /** 解析标量 / 行内列表 / 行内映射。 */
    private static Object parseScalar(String raw) {
        String s = raw.strip();
        if (s.isEmpty()) {
            return "";
        }
        if (s.startsWith("[") && s.endsWith("]")) {
            List<Object> list = new ArrayList<>();
            String inner = s.substring(1, s.length() - 1).strip();
            if (inner.isEmpty()) {
                return list;
            }
            for (String part : splitFlow(inner)) {
                list.add(parseScalar(part));
            }
            return list;
        }
        if (s.startsWith("{") && s.endsWith("}")) {
            Map<String, Object> map = new LinkedHashMap<>();
            String inner = s.substring(1, s.length() - 1).strip();
            if (inner.isEmpty()) {
                return map;
            }
            for (String part : splitFlow(inner)) {
                int c = indexOfKeyColon(part);
                if (c < 0) {
                    continue;
                }
                map.put(unquote(part.substring(0, c).strip()), parseScalar(part.substring(c + 1)));
            }
            return map;
        }
        if (s.startsWith("\"") || s.startsWith("'")) {
            return unquote(s);
        }
        if (s.equals("null") || s.equals("~") || s.equals("Null") || s.equals("NULL")) {
            return null;
        }
        if (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("yes") || s.equalsIgnoreCase("on")) {
            return Boolean.TRUE;
        }
        if (s.equalsIgnoreCase("false") || s.equalsIgnoreCase("no") || s.equalsIgnoreCase("off")) {
            return Boolean.FALSE;
        }
        // 数字：能完整解析成整数/浮点才当数字，否则当字符串
        try {
            if (s.matches("[-+]?\\d+")) {
                return Long.parseLong(s);
            }
            if (s.matches("[-+]?\\d*\\.\\d+([eE][-+]?\\d+)?")) {
                return Double.parseDouble(s);
            }
        } catch (NumberFormatException ignored) {
            // 落到字符串
        }
        return s;
    }

    /** 行内集合按逗号切分（忽略引号内的逗号）。 */
    private static List<String> splitFlow(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            }
            if (c == ',' && !inSingle && !inDouble) {
                out.add(cur.toString().strip());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString().strip());
        }
        return out;
    }

    // ------------------------------------------------------------------ //
    // 生成
    // ------------------------------------------------------------------ //

    /** 把嵌套 Map / List / 标量渲染为 YAML 文本。 */
    public static String dump(Map<String, Object> root) {
        StringBuilder sb = new StringBuilder();
        dumpMap(sb, root, 0);
        return sb.toString();
    }

    private static void dumpMap(StringBuilder sb, Map<String, Object> map, int indent) {
        String pad = " ".repeat(indent);
        for (Map.Entry<String, Object> e : map.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map) {
                Map<?, ?> sub = (Map<?, ?>) v;
                sb.append(pad).append(e.getKey()).append(':');
                if (sub.isEmpty()) {
                    sb.append(" {}");
                    sb.append('\n');
                } else {
                    sb.append('\n');
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) sub;
                    dumpMap(sb, typed, indent + 2);
                }
            } else if (v instanceof List) {
                List<?> list = (List<?>) v;
                sb.append(pad).append(e.getKey()).append(':');
                if (list.isEmpty()) {
                    sb.append(" []");
                    sb.append('\n');
                } else {
                    sb.append('\n');
                    dumpList(sb, list, indent + 2);
                }
            } else {
                sb.append(pad).append(e.getKey()).append(": ").append(scalarToYaml(v)).append('\n');
            }
        }
    }

    private static void dumpList(StringBuilder sb, List<?> list, int indent) {
        String pad = " ".repeat(indent);
        for (Object o : list) {
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                boolean first = true;
                for (Map.Entry<String, Object> e : m.entrySet()) {
                    if (first) {
                        sb.append(pad).append("- ").append(e.getKey()).append(": ");
                        first = false;
                    } else {
                        sb.append(pad).append("  ").append(e.getKey()).append(": ");
                    }
                    Object v = e.getValue();
                    if (v instanceof Map || v instanceof List) {
                        sb.append('\n');
                        if (v instanceof Map) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> sub = (Map<String, Object>) v;
                            dumpMap(sb, sub, indent + 4);
                        } else {
                            dumpList(sb, (List<?>) v, indent + 4);
                        }
                    } else {
                        sb.append(scalarToYaml(v)).append('\n');
                    }
                }
                if (first) {
                    sb.append(pad).append("- {}\n");
                }
            } else if (o instanceof List) {
                sb.append(pad).append("-\n");
                dumpList(sb, (List<?>) o, indent + 2);
            } else {
                sb.append(pad).append("- ").append(scalarToYaml(o)).append('\n');
            }
        }
    }

    private static String scalarToYaml(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Boolean || v instanceof Number) {
            return String.valueOf(v);
        }
        String s = String.valueOf(v);
        if (s.isEmpty()) {
            return "\"\"";
        }
        // 群号、投票关键词等字符串不能在保存再读取后变成数字或布尔值。
        if (s.matches("(?i:true|false|yes|no|on|off|null|~|[-+]?\\d+|[-+]?\\d*\\.\\d+([eE][-+]?\\d+)?)")) {
            return "\"" + s + "\"";
        }
        boolean needQuote = s.contains(":") || s.contains("#") || s.contains(" ")
                || s.contains("\n") || s.contains("\"") || s.contains("'")
                || s.startsWith("-") || s.startsWith("[") || s.startsWith("{")
                || s.startsWith("&") || s.startsWith("*") || s.startsWith("!")
                || s.startsWith("%") || s.startsWith("@") || s.startsWith("`");
        if (needQuote) {
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r") + "\"";
        }
        return s;
    }
}
