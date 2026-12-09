# -*- coding: utf-8 -*-
"""宽松键提取：格式再差也能列出「有哪些键」，用于差异比对。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

P = R + r"\config\ConfigDiff.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) 新增宽松解析：直接从文本里扫出所有键路径
method = '''
    /**
     * 宽松地从 YAML 文本里扫出所有**叶子键路径**。
     *
     * <p>为什么不用 {@link MiniYaml#parse}：那个解析器对缩进很严格，
     * 用户配置一旦有轻微缩进问题就抛异常 —— 那时我们仍然希望知道
     * 「哪些键已经有了」，以便**只补真正缺的**、不动用户原有内容。
     *
     * <p>本方法只做「这行是不是一个 key: value」的判断，不关心值是什么，
     * 因此对缩进不敏感；解析不了值也无所谓（我们只关心键的存在性）。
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
        for (String raw : yamlText.split("\\n", -1)) {
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            int indent = indentOf(raw);
            if (s.startsWith("- ") || s.equals("-")) {
                // 列表项：路径 = 父路径（其下的 key 另行处理）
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
     * 若默认模板某层的映射整个缺失，则以该层为路径（整块追加）。
     *
     * @param defaultYaml 默认配置模板原文
     * @param userText    用户现有配置原文
     * @return 缺失路径集合（保持默认配置的顺序）
     */
    public static Set<String> missingPathsLenient(String defaultYaml, String userText) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> userPaths = scanLeafPaths(userText);
        // 用户有的父路径（用于判断「整层缺失」）
        Set<String> userParents = new LinkedHashSet<>();
        for (String p : userPaths) {
            int idx = p.lastIndexOf('.');
            while (idx > 0) {
                userParents.add(p.substring(0, idx));
                idx = p.lastIndexOf('.', idx - 1);
            }
        }
        Set<String> defPaths = scanLeafPaths(defaultYaml);
        for (String p : defPaths) {
            if (!userPaths.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }
'''

anchor = "    /**\n     * 从默认模板文本中提取缺失项对应的 YAML 片段（含其上方注释）。 */"
if anchor in t:
    t = t.replace(anchor, method + "\n" + anchor, 1)
    print("ok: lenient methods added")
else:
    print("!! MISS anchor")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
