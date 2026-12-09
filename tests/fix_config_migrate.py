# -*- coding: utf-8 -*-
"""配置迁移：值缓存 → 用新模板重建 → 回填旧值。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\ConfigDiff.java"

t = io.open(P, encoding="utf-8").read()
o = t

method = '''
    // ------------------------------------------------------------------ //
    // 值缓存 + 新模板重建
    // ------------------------------------------------------------------ //

    /**
     * 把旧配置与新模板合并：生成新配置文件文本。
     *
     * <p><b>规则</b>：
     * <ul>
     *   <li>骨架 = 新模板（注释、说明、选项顺序都是**新版本**的）</li>
     *   <li>值 = 旧配置里的值（用户改过的原样保留）</li>
     *   <li>旧配置没有的键 → 用新模板的默认值</li>
     *   <li>旧配置里多出来的键 → **丢弃**（那是旧版本的选项，新版已无意义）</li>
     * </ul>
     *
     * <p>这样换模组后：用户的配置值一个不丢，而说明注释自动跟上新版本。
     *
     * @param templateYaml 新版默认配置模板
     * @param oldRoot      旧配置解析出的树
     * @return 合并后的配置文本
     */
    public static String mergeText(String templateYaml, Map<String, Object> oldRoot) {
        if (templateYaml == null) {
            return "";
        }
        String[] lines = templateYaml.split("\\n", -1);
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

            if (value.isEmpty()) {
                // 可能是映射（继续往下钻）或列表（整块处理）
                stack.add(key);
                indents.add(indent);
                out.add(raw);
                int j = i + 1;
                while (j < lines.length
                        && (lines[j].strip().isEmpty() || lines[j].strip().startsWith("#"))) {
                    j++;
                }
                boolean isList = j < lines.length && lines[j].strip().startsWith("- ");
                if (!isList) {
                    i++;
                    continue;
                }
                // 收集列表块：注释行 + 列表项
                List<String> comments = new ArrayList<>();
                List<String> items = new ArrayList<>();
                int k = j;
                while (k < lines.length) {
                    String l2 = lines[k];
                    String t2 = l2.strip();
                    if (t2.isEmpty()) {
                        k++;
                        continue;
                    }
                    if (t2.startsWith("#")) {
                        comments.add(l2);
                        k++;
                        continue;
                    }
                    if (indentOf(l2) == indent && t2.startsWith("- ")) {
                        items.add(l2);
                        k++;
                        continue;
                    }
                    break;
                }
                Object oldVal = lookup(oldRoot, String.join(".", stack));
                List<String> merged = null;
                if (oldVal instanceof List && !((List<?>) oldVal).isEmpty()) {
                    merged = new ArrayList<>();
                    for (Object o : (List<?>) oldVal) {
                        if (o instanceof Map || o instanceof List) {
                            // 复杂结构无法安全重建 → 保留模板原样
                            merged = null;
                            break;
                        }
                        merged.add(" ".repeat(Math.max(0, indent)) + "- " + formatScalar(o));
                    }
                }
                out.addAll(comments);
                if (merged != null) {
                    out.addAll(merged);
                } else {
                    out.addAll(items);
                }
                i = k;
                continue;
            }

            // 标量行：路径 = 父栈 + key
            String path = stack.isEmpty() ? key : String.join(".", stack) + "." + key;
            Object oldVal = lookup(oldRoot, path);
            if (oldVal != null && !(oldVal instanceof Map) && !(oldVal instanceof List)) {
                String[] parts = splitComment(value);
                String tail = parts[1] == null ? "" : " " + parts[1];
                out.add(" ".repeat(Math.max(0, indent)) + key + ": " + formatScalar(oldVal) + tail);
            } else {
                out.add(raw);
            }
            i++;
        }
        return String.join("\\n", out);
    }

    /** 按点分隔路径在树里取值；取不到返回 null。 */
    @SuppressWarnings("unchecked")
    public static Object lookup(Map<String, Object> root, String path) {
        if (root == null || path == null || path.isEmpty()) {
            return null;
        }
        Object cur = root;
        for (String part : path.split("\\\\.")) {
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
            if (c == '\\'' && !inDouble) {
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
        // 含特殊字符或原本带引号的 → 加引号
        if (s.isEmpty()) {
            return "\\"\\"";
        }
        if (s.contains(":") || s.contains("#") || s.contains("\\n")
                || s.startsWith(" ") || s.endsWith(" ")
                || s.equals("true") || s.equals("false") || s.equals("null")) {
            return "\\"" + s.replace("\\\\", "\\\\\\\\").replace("\\"", "\\\\\\"") + "\\"";
        }
        return s;
    }
'''

anchor = "    /**\n     * 从默认模板文本中提取缺失项对应的 YAML 片段（含其上方注释）。 */"
if anchor in t and "mergeText" not in t:
    t = t.replace(anchor, method + "\n" + anchor, 1)
    print("ok: mergeText added")
else:
    print("!! MISS anchor or exists")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
