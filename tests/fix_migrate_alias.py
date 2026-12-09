# -*- coding: utf-8 -*-
"""值回填升级版：路径变更也能对上（新旧路径别名映射 + 列表回填修正）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

# ---------- 1) ConfigDiff：加别名映射 ----------
P = R + r"\config\ConfigDiff.java"
t = io.open(P, encoding="utf-8").read()
o = t

alias = '''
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
'''

anchor = "    /** 按点分隔路径在树里取值；取不到返回 null。 */"
if anchor in t and "PATH_ALIASES" not in t:
    t = t.replace(anchor, alias + "\n" + anchor, 1)
    print("ok: aliases added")
elif "PATH_ALIASES" in t:
    print("skip: aliases exist")
else:
    print("!! MISS anchor")

# mergeText 里两处 lookup 换成 lookupWithAlias
t2 = t.replace("Object oldVal = lookup(oldRoot, String.join(\".\", stack));",
               "Object oldVal = lookupWithAlias(oldRoot, String.join(\".\", stack));")
t2 = t2.replace("Object oldVal = lookup(oldRoot, path);",
                "Object oldVal = lookupWithAlias(oldRoot, path);")
if t2 != t:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t2)
    print("ok: mergeText uses alias lookup")
else:
    print("written (aliases only)")

print("---- done ----")
