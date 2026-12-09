# -*- coding: utf-8 -*-
"""接线：语言持久化文件 + 全局默认语言持久化。"""
import io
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


# 1) 主类：设置 languageFile
edit(r"KeleServerLinkMod.java", [
    ("""        commandSystem.setAnnounceWizard(announceWizard);""",
     """        commandSystem.setAnnounceWizard(announceWizard);
        // 语言持久化：各群语言存独立文件（不动 config.yml，避免抹掉用户注释）
        java.nio.file.Path langDir = serverInstance.getServerDirectory()
                .resolve("config").resolve("keleserverlink");
        commandSystem.setLanguageFile(langDir.resolve("group_languages.json"));""", "language file"),
])

# 2) Lang：全局默认语言也持久化
edit(r"util\Lang.java", [
    ("""    /**
     * 切换全局语言。
     *
     * @param lang 语言代码（如 en_us / zh_cn）
     * @return 切换结果说明
     */
    public static String setLanguage(String lang) {""",
     """    /** 持久化文件（存全局默认语言）。 */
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
    }

    /**
     * 切换全局语言。
     *
     * @param lang 语言代码（如 en_us / zh_cn）
     * @return 切换结果说明
     */
    public static String setLanguage(String lang) {""", "Lang persist methods"),

    ("""        current = code;
        return t("cmd.lang.switched", code);
    }""",
     """        current = code;
        savePersisted();
        return t("cmd.lang.switched", code);
    }""", "Lang save on switch"),
])

print("---- done ----")
