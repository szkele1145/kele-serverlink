# -*- coding: utf-8 -*-
"""语言持久化改用 config.yml（Kele.language / Kele.group_languages）。

理由：v1.0.2 已有配置迁移机制 —— 值会被保留、注释会被更新到新版说明，
所以写 config.yml 不再是「抹掉注释」的问题。
"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- 1) CommandSystem：改用 config 存 ----------
edit(r"command\CommandSystem.java", [
    ('''     * <p><b>持久化</b>：存到 {@code config/keleserverlink/group_languages.json}，
     * 重启后保留（用户要求）。用独立文件而不是 config.yml —— 写 config.yml
     * 会用 MiniYaml 重写整个文件、抹掉用户手写的注释。
     */''',
     '''     * <p><b>持久化</b>：存进 {@code config.yml}（{@code Kele.language} 与
     * {@code Kele.group_languages}），重启后保留（用户要求）。
     * 现在可以安全写 config.yml —— v1.0.2 起有配置迁移机制：值会被保留，
     * 注释会自动更新到新版说明。
     */''', "comment"),

    ('''    /** 语言持久化文件（null = 不持久化）。 */
    private java.nio.file.Path languageFile;

    /**
     * 设置语言持久化文件并加载（启动时调用一次）。
     */
    public void setLanguageFile(java.nio.file.Path file) {
        this.languageFile = file;
        loadLanguages();
    }''',
     '''    /**
     * 从 config.yml 加载各群语言（启动时调用一次）。
     *
     * <p>存 {@code Kele.group_languages}（群号 → 语言代码）。
     */
    public void loadLanguagesFromConfig() {
        try {
            Object raw = config.getRaw("Kele.group_languages", null);
            if (!(raw instanceof java.util.Map)) {
                return;
            }
            int n = 0;
            for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) raw).entrySet()) {
                String v = String.valueOf(e.getValue());
                if (!v.isEmpty() && com.kele.serverlink.util.Lang.available().contains(v)) {
                    groupLanguages.put(String.valueOf(e.getKey()), v);
                    n++;
                }
            }
            if (n > 0) {
                LOGGER.info("[语言] 已加载 {} 个群的语言设置", n);
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取群语言设置失败（已忽略）：{}", e.toString());
        }
    }''', "load from config"),

    ('''    /** 设置该群的语言（并写盘持久化）。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId == null || groupId.isEmpty() || lang == null || lang.isEmpty()) {
            return;
        }
        groupLanguages.put(groupId, lang);
        saveLanguages();
    }''',
     '''    /** 设置该群的语言（并写进 config.yml 持久化）。 */
    public void setGroupLanguage(String groupId, String lang) {
        if (groupId == null || groupId.isEmpty() || lang == null || lang.isEmpty()) {
            return;
        }
        groupLanguages.put(groupId, lang);
        saveLanguages();
    }''', "set group lang"),

    ('''    /** 把各群语言写到文件。 */
    private void saveLanguages() {
        java.nio.file.Path f = languageFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            for (java.util.Map.Entry<String, String> e : groupLanguages.entrySet()) {
                o.addProperty(e.getKey(), e.getValue());
            }
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(o),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存群语言设置失败：{}", e.toString());
        }
    }''',
     '''    /**
     * 把各群语言写进 config.yml。
     *
     * <p>用 {@code config.set(...)} + {@code config.save()}。save() 会用
     * MiniYaml 重写整个文件（丢注释）—— 但 v1.0.2 起有迁移机制：下次启动
     * 会用新模板重建并把值带回，注释自动更新到新版说明。
     */
    private void saveLanguages() {
        try {
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, String> e : groupLanguages.entrySet()) {
                map.put(e.getKey(), e.getValue());
            }
            config.set("Kele.group_languages", map);
            config.save();
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存群语言设置失败：{}", e.toString());
        }
    }''', "save to config"),
])

# ---------- 2) Lang：全局语言也进 config ----------
edit(r"util\Lang.java", [
    ('''    /** 持久化文件（存全局默认语言）。 */
    private static java.nio.file.Path persistFile;

    /**
     * 设置持久化文件并加载保存过的全局语言。
     *
     * <p>用户要求：改了自动持久化 —— 重启后仍保持上次的语言。
     */
    public static void setPersistFile(java.nio.file.Path file) {
        persistFile = file;
        loadPersisted();
    }

    /** 读取保存过的全局语言。 */
    private static void loadPersisted() {
        if (persistFile == null || !java.nio.file.Files.exists(persistFile)) {
            return;
        }
        try {
            String text = java.nio.file.Files.readString(persistFile,
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            if (!text.isEmpty() && BUILTIN.containsKey(text)) {
                current = text;
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取全局语言失败（已忽略）：{}", e.toString());
        }
    }

    /** 保存全局语言。 */
    private static void savePersisted() {
        if (persistFile == null) {
            return;
        }
        try {
            if (persistFile.getParent() != null) {
                java.nio.file.Files.createDirectories(persistFile.getParent());
            }
            java.nio.file.Files.writeString(persistFile, current,
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存全局语言失败：{}", e.toString());
        }
    }''',
     '''    /**
     * 全局默认语言的持久化回调（由 CommandSystem 接到 config.yml 上）。
     *
     * <p>存 {@code Kele.language}。用 config.yml 而不是独立文件：v1.0.2 起
     * 有配置迁移机制，值会被保留、注释自动更新到新版说明。
     */
    private static volatile Runnable persistHook;

    /** 设置持久化回调（保存全局语言）。 */
    public static void setPersistHook(Runnable hook) {
        persistHook = hook;
        if (hook != null) {
            loadPersisted();
        }
    }

    /** 读取保存过的全局语言（由回调提供）。 */
    private static void loadPersisted() {
        try {
            String saved = persistGetter == null ? null : persistGetter.get();
            if (saved != null && !saved.isEmpty() && BUILTIN.containsKey(saved)) {
                current = saved;
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 读取全局语言失败（已忽略）：{}", e.toString());
        }
    }

    /** 读取保存过的全局语言的取值器。 */
    private static volatile java.util.function.Supplier<String> persistGetter;

    /** 设置读取全局语言的取值器。 */
    public static void setPersistGetter(java.util.function.Supplier<String> getter) {
        persistGetter = getter;
    }

    /** 保存全局语言。 */
    private static void savePersisted() {
        try {
            if (persistHook != null) {
                persistHook.run();
            }
        } catch (Exception e) {
            LOGGER.warn("[语言] 保存全局语言失败：{}", e.toString());
        }
    }''', "Lang persist via config"),
])

# ---------- 3) 主类接线 ----------
edit(r"KeleServerLinkMod.java", [
    ('''        commandSystem.setLanguageFile(langDir.resolve("group_languages.json"));
        // 全局默认语言（/kele language 改的）也持久化
        com.kele.serverlink.util.Lang.setPersistFile(langDir.resolve("language.txt"));''',
     '''        // 语言持久化到 config.yml（Kele.language / Kele.group_languages）
        commandSystem.loadLanguagesFromConfig();
        com.kele.serverlink.util.Lang.setPersistGetter(
                () -> commandSystem.configString("Kele.language", ""));
        com.kele.serverlink.util.Lang.setPersistHook(() -> {
            commandSystem.setConfigString("Kele.language",
                    com.kele.serverlink.util.Lang.current());
        });''', "main wiring"),
])

print("---- done ----")
