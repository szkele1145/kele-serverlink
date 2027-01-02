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
 *   <li>行内列表 {@code [a, b, c]} / 行内映射 {@code {a: 1}}</li>
 *   <li>块列表（{@code - item}，含与键同缩进的序列）</li>
 *   <li>标量：字符串 / 整数 / 浮点 / 布尔 / null</li>
 *   <li>注释（{@code #}）与空行</li>
 * </ul>
 *
 * <p>刻意**不支持**的：锚点、别名、多行块标量（{@code |} / {@code >}）、
 * 复杂键。遇到不支持的写法或解析不完的行**明确抛错**，绝不静默丢行 ——
 * 静默丢行会在下一次保存时把丢失永久写回文件。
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

    private record Line(String text, int no) {
    }

    /**
     * 解析 YAML 文本为嵌套 Map / List / 标量。
     *
     * @param text YAML 文本
     * @return 顶层映射（空文档返回空 Map）
     * @throws YamlException 有任何一行无法解析或未被消费时抛出（不丢行）
     */
    public static Map<String, Object> parse(String text) {
        List<Line> lines = new ArrayList<>();
        int lineNo = 0;
        for (String raw : (text == null ? "" : text).split("\n", -1)) {
            lineNo++;
            String expanded = expandLeadingTabs(raw);
            String stripped = stripComment(expanded).stripTrailing();
            if (stripped.isBlank()) {
                continue;
            }
            if (stripped.strip().equals("---")) {
                if (!lines.isEmpty()) {
                    throw new YamlException(lineNo, "不支持多文档 YAML（第二个 ---）");
                }
                continue;
            }
            if (stripped.strip().equals("...")) {
                // 文档结束标记：其后若还有内容会在下面作为未消费行报错，
                // 这里先记为一行占位以便定位。
                lines.add(new Line(stripped, lineNo));
                continue;
            }
            lines.add(new Line(stripped, lineNo));
        }
        if (lines.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Cursor cursor = new Cursor(lines);
        Object value = parseBlock(cursor, 0);
        if (cursor.hasNext()) {
            Line rest = cursor.peek();
            throw new YamlException(rest.no(),
                    "无法解析的行（缩进或结构不被支持，未做静默丢弃）: " + rest.text().strip());
        }
        if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            return map;
        }
        throw new YamlException(lines.get(0).no(), "顶层必须是映射（key: value），不能是列表或标量");
    }

    /** 只展开行首缩进里的 tab（值内部的 tab 是数据，不能动）。 */
    private static String expandLeadingTabs(String raw) {
        int i = 0;
        while (i < raw.length() && (raw.charAt(i) == ' ' || raw.charAt(i) == '\t')) {
            i++;
        }
        if (raw.substring(0, i).indexOf('\t') < 0) {
            return raw;
        }
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < i; j++) {
            if (raw.charAt(j) == '\t') {
                sb.append(" ".repeat(4 - (sb.length() % 4)));
            } else {
                sb.append(' ');
            }
        }
        return sb.append(raw.substring(i)).toString();
    }

    /**
     * 行注释剥离：只处理不在引号内的 {@code #}。
     *
     * <p>引号只在「值开始」位置（行首或 {@code : [ { , -} 之后）才算引号，
     * 否则 {@code don't # 注释} 里的撇号会误开单引号状态、注释剥不掉。
     * 双引号内 {@code \"} 是转义、单引号内 {@code ''} 是转义，都不关引号。
     */
    static String stripComment(String line) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inDouble) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if ((c == '\'' || c == '"') && isQuoteStart(line, i)) {
                if (c == '\'') {
                    inSingle = true;
                } else {
                    inDouble = true;
                }
            } else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    /** 该位置的引号是否处于「值开始」处（而非普通单词里的撇号）。 */
    private static boolean isQuoteStart(String s, int i) {
        for (int j = i - 1; j >= 0; j--) {
            char p = s.charAt(j);
            if (p == ' ' || p == '\t') {
                continue;
            }
            return p == ':' || p == '[' || p == '{' || p == ',' || p == '-';
        }
        return true;
    }

    private static final class Cursor {
        private final List<Line> lines;
        private int pos;

        Cursor(List<Line> lines) {
            this.lines = lines;
        }

        boolean hasNext() {
            return pos < lines.size();
        }

        Line peek() {
            return lines.get(pos);
        }

        Line next() {
            return lines.get(pos++);
        }
    }

    /** 解析一个缩进块（映射或列表）。 */
    private static Object parseBlock(Cursor cursor, int minIndent) {
        if (!cursor.hasNext()) {
            return new LinkedHashMap<String, Object>();
        }
        Line first = cursor.peek();
        int firstIndent = indentOf(first.text());
        if (firstIndent < minIndent) {
            return new LinkedHashMap<String, Object>();
        }
        if (isListItem(first.text())) {
            return parseList(cursor, firstIndent);
        }
        return parseMap(cursor, firstIndent);
    }

    /**
     * 解析「key:」之后的值块。
     *
     * <p>YAML 允许块序列与键**同缩进**：
     * <pre>
     * key:
     * - a
     * - b
     * </pre>
     * 旧实现要求列表必须比键更深，同级序列会被整段静默丢弃。
     */
    private static Object parseValueBlock(Cursor cursor, int keyIndent) {
        if (cursor.hasNext()) {
            Line next = cursor.peek();
            int ind = indentOf(next.text());
            if (isListItem(next.text()) && ind >= keyIndent) {
                return parseList(cursor, ind);
            }
            if (ind <= keyIndent) {
                // 没有子块：保持历史语义返回空映射（custom_group_name 等
                // 「只有注释占位」的段靠这个拿到空 Map 而不是 null）。
                return new LinkedHashMap<String, Object>();
            }
        }
        return parseBlock(cursor, keyIndent + 1);
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static boolean isListItem(String line) {
        String body = line.strip();
        return body.equals("-") || body.startsWith("- ") || body.startsWith("-\t");
    }

    private static List<Object> parseList(Cursor cursor, int indent) {
        List<Object> list = new ArrayList<>();
        while (cursor.hasNext()) {
            Line line = cursor.peek();
            int cur = indentOf(line.text());
            if (cur < indent) {
                break;
            }
            if (cur > indent) {
                throw new YamlException(line.no(),
                        "缩进异常（列表项的续行未被支持）: " + line.text().strip());
            }
            if (!isListItem(line.text())) {
                break;
            }
            cursor.next();
            String body = line.text().strip();
            String rest = body.equals("-") ? "" : body.substring(2).strip();
            if (rest.isEmpty()) {
                // 空占位项（"- " 后无内容）：配置里常见于「预留空位」。
                // 不能塞一个空 Map 进列表 —— 上层 String.valueOf 会把它变成
                // 字面量 "{}"，凭空造出一个名为 "{}" 的目标群。跳过；
                // 但若下面真有嵌套块，则它是嵌套列表/映射项，保留。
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
            } else if (!rest.startsWith("[") && !rest.startsWith("{")
                    && indexOfKeyColon(rest) >= 0) {
                // "- key: value" —— 列表项本身是一个映射
                list.add(parseListMapItem(cursor, indent, rest, line.no()));
            } else {
                list.add(parseScalar(collectFlow(cursor, rest, line.no()), line.no()));
            }
        }
        return list;
    }

    /** 解析「- key: value」形式的列表映射项（含后续同项的键）。 */
    private static Map<String, Object> parseListMapItem(Cursor cursor, int indent,
                                                        String firstRest, int firstLineNo) {
        Map<String, Object> item = new LinkedHashMap<>();
        String rest = firstRest;
        int lineNo = firstLineNo;
        // 列表项内键的逻辑缩进（"- " 占 2 列）
        int keyIndent = indent + 2;
        while (true) {
            int colon = indexOfKeyColon(rest);
            if (colon < 0) {
                throw new YamlException(lineNo, "无法解析的列表映射项: " + rest);
            }
            String key = unquote(rest.substring(0, colon).strip(), lineNo);
            if (key.isEmpty()) {
                throw new YamlException(lineNo, "键不能为空");
            }
            if (item.containsKey(key)) {
                throw new YamlException(lineNo, "重复的键: " + key);
            }
            String value = rest.substring(colon + 1).strip();
            if (value.isEmpty()) {
                item.put(key, parseValueBlock(cursor, keyIndent));
            } else {
                item.put(key, parseScalar(collectFlow(cursor, value, lineNo), lineNo));
            }
            // 同项的后续键：缩进比列表标记深、且不是新的列表项
            if (!cursor.hasNext()) {
                break;
            }
            Line peek = cursor.peek();
            int peekIndent = indentOf(peek.text());
            if (peekIndent <= indent || isListItem(peek.text())) {
                break;
            }
            String peekBody = peek.text().strip();
            if (indexOfKeyColon(peekBody) < 0) {
                throw new YamlException(peek.no(),
                        "缩进异常（列表映射项的续行无法解析）: " + peekBody);
            }
            cursor.next();
            rest = peekBody;
            lineNo = peek.no();
            keyIndent = peekIndent;
        }
        return item;
    }

    private static Map<String, Object> parseMap(Cursor cursor, int indent) {
        Map<String, Object> map = new LinkedHashMap<>();
        while (cursor.hasNext()) {
            Line line = cursor.peek();
            int cur = indentOf(line.text());
            if (cur < indent) {
                break;
            }
            if (cur > indent) {
                throw new YamlException(line.no(), "缩进异常（比上一行更深），请检查格式");
            }
            String body = line.text().strip();
            if (isListItem(line.text())) {
                break;
            }
            int colon = indexOfKeyColon(body);
            if (colon < 0) {
                throw new YamlException(line.no(), "无法解析的行: " + body);
            }
            cursor.next();
            String key = unquote(body.substring(0, colon).strip(), line.no());
            if (key.isEmpty()) {
                throw new YamlException(line.no(), "键不能为空");
            }
            if (map.containsKey(key)) {
                // 重复键在 YAML 里是错误；静默覆盖会丢掉先写的那份值。
                throw new YamlException(line.no(), "重复的键: " + key);
            }
            String value = body.substring(colon + 1).strip();
            if (value.isEmpty()) {
                map.put(key, parseValueBlock(cursor, indent));
            } else {
                map.put(key, parseScalar(collectFlow(cursor, value, line.no()), line.no()));
            }
        }
        return map;
    }

    /**
     * 行内集合/引号跨行时把续行并进来（如手写的多行 {@code [a,\n b]}）。
     * 到文件尾仍不闭合则抛错，而不是把残缺文本当字符串吞掉。
     */
    private static String collectFlow(Cursor cursor, String value, int lineNo) {
        String v = value.strip();
        if (!v.startsWith("[") && !v.startsWith("{")
                && !v.startsWith("\"") && !v.startsWith("'")) {
            // 普通标量里的括号/引号不是结构，不能因此吞掉后续行。
            return value;
        }
        StringBuilder sb = new StringBuilder(value);
        while (needsContinuation(sb.toString())) {
            if (!cursor.hasNext()) {
                throw new YamlException(lineNo, "行内集合或引号未闭合: " + value);
            }
            sb.append(' ').append(cursor.next().text().strip());
        }
        return sb.toString();
    }

    /** 括号未配平或引号未闭合时需要续行。 */
    private static boolean needsContinuation(String s) {
        boolean inSingle = false;
        boolean inDouble = false;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inDouble) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if ((c == '\'' || c == '"') && isQuoteStart(s, i)) {
                if (c == '\'') {
                    inSingle = true;
                } else {
                    inDouble = true;
                }
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                depth--;
            }
        }
        return inSingle || inDouble || depth > 0;
    }

    /**
     * 找「键: 值」里的冒号位置。
     *
     * <p>不能直接用 {@code indexOf(':')}：值里可能含冒号（如
     * {@code url: http://x}），键也可能是带冒号的引号字符串
     * （chat_templates 的 {@code "- \"{sender}: \": 1"}）。规则：跳过引号内
     * 内容，找**第一个**后跟空白或行尾的冒号。
     */
    static int indexOfKeyColon(String s) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inDouble) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if ((c == '\'' || c == '"') && isQuoteStart(s, i)) {
                if (c == '\'') {
                    inSingle = true;
                } else {
                    inDouble = true;
                }
            } else if (c == ':'
                    && (i == s.length() - 1 || Character.isWhitespace(s.charAt(i + 1)))) {
                return i;
            }
        }
        return -1;
    }

    /** 行内映射里找键值冒号：深度 0、引号外的第一个冒号（允许 {@code {a:1}}）。 */
    private static int indexOfFlowColon(String s) {
        boolean inSingle = false;
        boolean inDouble = false;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inDouble) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if ((c == '\'' || c == '"') && isQuoteStart(s, i)) {
                if (c == '\'') {
                    inSingle = true;
                } else {
                    inDouble = true;
                }
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                depth--;
            } else if (c == ':' && depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 去引号并处理转义：双引号 {@code \" \\ \n \r \t \\uXXXX} 等，
     * 单引号 {@code ''} → {@code '}。引号未闭合或引号后有残余文本时抛错。
     */
    static String unquote(String s, int lineNo) {
        if (s.length() < 2) {
            if (s.startsWith("\"") || s.startsWith("'")) {
                throw new YamlException(lineNo, "引号未闭合: " + s);
            }
            return s;
        }
        char a = s.charAt(0);
        if (a != '"' && a != '\'') {
            return s;
        }
        if (s.charAt(s.length() - 1) != a) {
            throw new YamlException(lineNo, "引号未闭合或引号后有残余文本: " + s);
        }
        String inner = s.substring(1, s.length() - 1);
        if (a == '\'') {
            return inner.replace("''", "'");
        }
        StringBuilder sb = new StringBuilder(inner.length());
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c != '\\' || i + 1 >= inner.length()) {
                sb.append(c);
                continue;
            }
            char e = inner.charAt(++i);
            switch (e) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case '0' -> sb.append('\0');
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'u' -> {
                    if (i + 4 < inner.length()) {
                        try {
                            sb.append((char) Integer.parseInt(inner.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException ex) {
                            throw new YamlException(lineNo, "非法 \\u 转义: " + s);
                        }
                    } else {
                        throw new YamlException(lineNo, "非法 \\u 转义: " + s);
                    }
                }
                case 'x' -> {
                    if (i + 2 < inner.length()) {
                        try {
                            sb.append((char) Integer.parseInt(inner.substring(i + 1, i + 3), 16));
                            i += 2;
                        } catch (NumberFormatException ex) {
                            throw new YamlException(lineNo, "非法 \\x 转义: " + s);
                        }
                    } else {
                        throw new YamlException(lineNo, "非法 \\x 转义: " + s);
                    }
                }
                default -> throw new YamlException(lineNo, "不支持的转义 \\" + e + ": " + s);
            }
        }
        return sb.toString();
    }

    /** 解析标量 / 行内列表 / 行内映射。 */
    private static Object parseScalar(String raw, int lineNo) {
        String s = raw.strip();
        if (s.isEmpty()) {
            return "";
        }
        if (s.startsWith("[")) {
            if (!s.endsWith("]")) {
                throw new YamlException(lineNo, "行内列表未闭合: " + s);
            }
            List<Object> list = new ArrayList<>();
            String inner = s.substring(1, s.length() - 1).strip();
            if (inner.isEmpty()) {
                return list;
            }
            for (String part : splitFlow(inner)) {
                list.add(part.isEmpty() ? null : parseScalar(part, lineNo));
            }
            return list;
        }
        if (s.startsWith("{")) {
            if (!s.endsWith("}")) {
                throw new YamlException(lineNo, "行内映射未闭合: " + s);
            }
            Map<String, Object> map = new LinkedHashMap<>();
            String inner = s.substring(1, s.length() - 1).strip();
            if (inner.isEmpty()) {
                return map;
            }
            for (String part : splitFlow(inner)) {
                int c = indexOfFlowColon(part);
                if (c < 0) {
                    throw new YamlException(lineNo, "行内映射项缺少冒号: " + part);
                }
                String key = unquote(part.substring(0, c).strip(), lineNo);
                if (map.containsKey(key)) {
                    throw new YamlException(lineNo, "重复的键: " + key);
                }
                String v = part.substring(c + 1).strip();
                map.put(key, v.isEmpty() ? null : parseScalar(v, lineNo));
            }
            return map;
        }
        if (s.startsWith("\"") || s.startsWith("'")) {
            return unquote(s, lineNo);
        }
        char first = s.charAt(0);
        if (first == '|' || first == '>' || first == '&' || first == '*'
                || first == '!') {
            // 块标量/锚点/别名/标签：不支持就明确报错，不能把 "|"
            // 当字符串吞掉、把后续行丢掉。
            throw new YamlException(lineNo,
                    "不支持的 YAML 写法（块标量/锚点/别名/标签）: " + s);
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
        if (s.equals(".inf") || s.equals(".Inf") || s.equals(".INF")
                || s.equals("+.inf") || s.equals("+.Inf") || s.equals("+.INF")) {
            return Double.POSITIVE_INFINITY;
        }
        if (s.equals("-.inf") || s.equals("-.Inf") || s.equals("-.INF")) {
            return Double.NEGATIVE_INFINITY;
        }
        if (s.equals(".nan") || s.equals(".NaN") || s.equals(".NAN")) {
            return Double.NaN;
        }
        try {
            if (s.matches("[-+]?0[xX][0-9a-fA-F_]+")) {
                String digits = s.replace("_", "").replaceFirst("(?i)^[-+]?0x", "");
                return Long.parseLong(digits, 16) * (s.startsWith("-") ? -1 : 1);
            }
            if (s.matches("[-+]?0[oO][0-7_]+")) {
                String digits = s.replace("_", "").replaceFirst("(?i)^[-+]?0o", "");
                return Long.parseLong(digits, 8) * (s.startsWith("-") ? -1 : 1);
            }
            if (s.matches("[-+]?0[bB][01_]+")) {
                String digits = s.replace("_", "").replaceFirst("(?i)^[-+]?0b", "");
                return Long.parseLong(digits, 2) * (s.startsWith("-") ? -1 : 1);
            }
            if (s.matches("[-+]?\\d[\\d_]*")) {
                return Long.parseLong(s.replace("_", ""));
            }
            if (s.matches("[-+]?(\\d[\\d_]*)?\\.\\d+([eE][-+]?\\d+)?")
                    || s.matches("[-+]?\\d[\\d_]*[eE][-+]?\\d+")
                    || s.matches("[-+]?\\d[\\d_]*\\.([eE][-+]?\\d+)?")) {
                return Double.parseDouble(s.replace("_", ""));
            }
        } catch (NumberFormatException ignored) {
            // 溢出等：落到字符串，dump 时会加引号保持字符串身份
        }
        return s;
    }

    /** 行内集合按逗号切分（忽略引号与嵌套括号内的逗号）。 */
    private static List<String> splitFlow(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inDouble) {
                cur.append(c);
                if (c == '\\' && i + 1 < s.length()) {
                    cur.append(s.charAt(++i));
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                cur.append(c);
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        cur.append(s.charAt(++i));
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if ((c == '\'' || c == '"') && isQuoteStart(s, i)) {
                if (c == '\'') {
                    inSingle = true;
                } else {
                    inDouble = true;
                }
                cur.append(c);
            } else if (c == '[' || c == '{') {
                depth++;
                cur.append(c);
            } else if (c == ']' || c == '}') {
                depth--;
                cur.append(c);
            } else if (c == ',' && depth == 0) {
                out.add(cur.toString().strip());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0 || s.strip().endsWith(",")) {
            // 末尾逗号不产生额外空项；只有真的有内容才收尾
            if (cur.length() > 0) {
                out.add(cur.toString().strip());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ //
    // 生成
    // ------------------------------------------------------------------ //

    /** 把嵌套 Map / List / 标量渲染为 YAML 文本。 */
    public static String dump(Map<String, Object> root) {
        StringBuilder sb = new StringBuilder();
        if (root != null) {
            dumpMap(sb, root, 0);
        }
        return sb.toString();
    }

    private static void dumpMap(StringBuilder sb, Map<?, ?> map, int indent) {
        String pad = " ".repeat(indent);
        for (Map.Entry<?, ?> e : map.entrySet()) {
            Object v = e.getValue();
            String key = formatScalar(String.valueOf(e.getKey()));
            if (v instanceof Map) {
                Map<?, ?> sub = (Map<?, ?>) v;
                sb.append(pad).append(key).append(':');
                if (sub.isEmpty()) {
                    sb.append(" {}\n");
                } else {
                    sb.append('\n');
                    dumpMap(sb, sub, indent + 2);
                }
            } else if (v instanceof List) {
                List<?> list = (List<?>) v;
                sb.append(pad).append(key).append(':');
                if (list.isEmpty()) {
                    sb.append(" []\n");
                } else {
                    sb.append('\n');
                    dumpList(sb, list, indent + 2);
                }
            } else {
                sb.append(pad).append(key).append(": ").append(formatScalar(v)).append('\n');
            }
        }
    }

    private static void dumpList(StringBuilder sb, List<?> list, int indent) {
        String pad = " ".repeat(indent);
        for (Object o : list) {
            if (o instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) o;
                if (m.isEmpty()) {
                    sb.append(pad).append("- {}\n");
                    continue;
                }
                boolean first = true;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    String key = formatScalar(String.valueOf(e.getKey()));
                    sb.append(pad).append(first ? "- " : "  ").append(key).append(':');
                    first = false;
                    Object v = e.getValue();
                    if (v instanceof Map) {
                        Map<?, ?> sub = (Map<?, ?>) v;
                        if (sub.isEmpty()) {
                            sb.append(" {}\n");
                        } else {
                            sb.append('\n');
                            dumpMap(sb, sub, indent + 4);
                        }
                    } else if (v instanceof List) {
                        List<?> sub = (List<?>) v;
                        if (sub.isEmpty()) {
                            sb.append(" []\n");
                        } else {
                            sb.append('\n');
                            dumpList(sb, sub, indent + 4);
                        }
                    } else {
                        sb.append(' ').append(formatScalar(v)).append('\n');
                    }
                }
            } else if (o instanceof List) {
                List<?> sub = (List<?>) o;
                if (sub.isEmpty()) {
                    sb.append(pad).append("- []\n");
                } else {
                    sb.append(pad).append("-\n");
                    dumpList(sb, sub, indent + 2);
                }
            } else {
                sb.append(pad).append("- ").append(formatScalar(o)).append('\n');
            }
        }
    }

    /**
     * 标量 → YAML 文本（块与行内上下文都安全）。
     *
     * <p>字符串只要有任何可能被重新解析成别的类型/结构的风险就加双引号：
     * 群号 {@code "123"}、投票词 {@code "yes"}、含冒号/井号/逗号/括号的
     * 模板文本等，保存再读取后必须还是原来的字符串。
     */
    public static String formatScalar(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof Boolean) {
            return ((Boolean) v) ? "true" : "false";
        }
        if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d)) {
                return ".nan";
            }
            if (d == Double.POSITIVE_INFINITY) {
                return ".inf";
            }
            if (d == Double.NEGATIVE_INFINITY) {
                return "-.inf";
            }
            return String.valueOf(v);
        }
        if (v instanceof Number) {
            return String.valueOf(v);
        }
        String s = String.valueOf(v);
        if (!needsQuote(s)) {
            return s;
        }
        return quote(s);
    }

    /** 字符串双引号转义（与 {@link #unquote} 互逆）。 */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (Character.isISOControl(c)) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static boolean needsQuote(String s) {
        if (s.isEmpty() || !s.equals(s.strip())) {
            return true;
        }
        if (s.matches("(?i:true|false|yes|no|on|off|null|~|\\.nan|[-+]?\\.inf"
                + "|[-+]?\\d[\\d_]*|[-+]?0[xX][0-9a-fA-F_]+|[-+]?0[oO][0-7_]+"
                + "|[-+]?0[bB][01_]+|[-+]?(\\d[\\d_]*)?\\.\\d+([eE][-+]?\\d+)?"
                + "|[-+]?\\d[\\d_]*[eE][-+]?\\d+|[-+]?\\d[\\d_]*\\.)")) {
            return true;
        }
        if (s.equals("---") || s.equals("...")) {
            return true;
        }
        char first = s.charAt(0);
        if ("-?:,[]{}#&*!|>'\"%@`".indexOf(first) >= 0) {
            return true;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c) || c == '"' || c == '\'' || c == '\\'
                    || c == ':' || c == '#' || c == ',' || c == '[' || c == ']'
                    || c == '{' || c == '}' || c == ' ' || c == '\t') {
                return true;
            }
        }
        return false;
    }

    /**
     * 任意值 → 行内（flow）YAML：Map/List 递归，字符串一律带引号。
     * 用于把列表-of-映射写成单行 {@code - {"key": "value"}}。
     */
    public static String formatFlow(Object v) {
        if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                sb.append(quote(String.valueOf(e.getKey())))
                        .append(": ").append(formatFlow(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (v instanceof List) {
            List<?> list = (List<?>) v;
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object o : list) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                sb.append(formatFlow(o));
            }
            return sb.append(']').toString();
        }
        if (v instanceof String) {
            return quote((String) v);
        }
        return formatScalar(v);
    }
}
