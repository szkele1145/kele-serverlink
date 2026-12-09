# -*- coding: utf-8 -*-
"""语言持久化：各群语言存 group_languages.json，重启后保留。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

P = R + r"\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''    /**
     * 各群的语言（群内 #语言 en_us 切换）。
     *
     * <p>按群保存而不是全局：同一个 bot 服务多个群时，不同群可能需要
     * 不同语言。游戏内 {@code /kele language} 改的是全局默认语言。
     */
    private final java.util.Map<String, String> groupLanguages =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 取该群的语言（没有则用全局默认）。 */
    public String langOf(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        return groupLanguages.getOrDefault(groupId, com.kele.serverlink.util.Lang.current());
    }

    /** 设置该群的语言。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId != null && !groupId.isEmpty()) {
            groupLanguages.put(groupId, lang);
        }
    }'''

new = '''    /**
     * 各群的语言（群内 #语言 en_us 切换）。
     *
     * <p>按群保存而不是全局：同一个 bot 服务多个群时，不同群可能需要
     * 不同语言。游戏内 {@code /kele language} 改的是全局默认语言。
     *
     * <p><b>持久化</b>：存到 {@code config/keleserverlink/group_languages.json}，
     * 重启后保留（用户要求）。用独立文件而不是 config.yml —— 写 config.yml
     * 会用 MiniYaml 重写整个文件、抹掉用户手写的注释。
     */
    private final java.util.Map<String, String> groupLanguages =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 语言持久化文件（null = 不持久化）。 */
    private java.nio.file.Path languageFile;

    /**
     * 设置语言持久化文件并加载（启动时调用一次）。
     */
    public void setLanguageFile(java.nio.file.Path file) {
        this.languageFile = file;
        loadLanguages();
    }

    /** 取该群的语言（没有则用全局默认）。 */
    public String langOf(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return com.kele.serverlink.util.Lang.current();
        }
        return groupLanguages.getOrDefault(groupId, com.kele.serverlink.util.Lang.current());
    }

    /** 设置该群的语言（并写盘持久化）。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId == null || groupId.isEmpty() || lang == null || lang.isEmpty()) {
            return;
        }
        groupLanguages.put(groupId, lang);
        saveLanguages();
    }

    /** 读取持久化的各群语言。 */
    private void loadLanguages() {
        java.nio.file.Path f = languageFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            String text = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            com.google.gson.JsonObject o =
                    com.google.gson.JsonParser.parseString(text).getAsJsonObject();
            int n = 0;
            for (Map.Entry<String, com.google.gson.JsonElement> e : o.entrySet()) {
                String v = e.getValue().getAsString();
                if (!v.isEmpty() && com.kele.serverlink.util.Lang.available().contains(v)) {
                    groupLanguages.put(e.getKey(), v);
                    n++;
                }
            }
            if (n > 0) {
                LOGGER.info("[语言] 已加载 {} 个群的语言设置", n);
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取群语言设置失败（已忽略）：{}", e.toString());
        }
    }

    /** 把各群语言写到文件。 */
    private void saveLanguages() {
        java.nio.file.Path f = languageFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            for (Map.Entry<String, String> e : groupLanguages.entrySet()) {
                o.addProperty(e.getKey(), e.getValue());
            }
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(o),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存群语言设置失败：{}", e.toString());
        }
    }'''

if old in t:
    t = t.replace(old, new, 1)
    print("ok: language persistence")
else:
    print("!! MISS: groupLanguages block")

# LOGGER 字段
if "private static final" not in t.split("groupLanguages")[0][-400:]:
    pass
if "LOGGER.info" in t and "LOGGER =" not in t:
    # 加 LOGGER 字段
    anchor = "    /** 违禁词系统。 */"
    decl = '''    /** 日志。 */
    private static final com.kele.serverlink.util.KeleFileLog LOGGER =
            com.kele.serverlink.util.KeleFileLog.get("CommandSystem");

'''
    if anchor in t:
        t = t.replace(anchor, decl + anchor, 1)
        print("ok: LOGGER field")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
