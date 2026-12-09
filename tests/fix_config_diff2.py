# -*- coding: utf-8 -*-
"""补齐逻辑完全隔离：用户配置格式再差也不能影响 mod 启动。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) load()：把补齐调用包在 try/catch 里，且**在 parse 之后**
old = '''        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        // 配置差异更新：补齐新版新增的项（保留用户注释与已改的值）
        appendMissingDefaults(text);'''
new = '''        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        // 配置差异更新：补齐新版新增的项。
        // **完全隔离**：用户配置格式再离谱（缩进乱、引号缺）也不能影响
        // mod 启动 —— 补齐失败只记日志，不抛。
        try {
            appendMissingDefaults(text);
        } catch (Throwable e) {
            LOGGER.warn("[配置] 差异更新失败，已跳过（不影响启动）：{}", e.toString());
        }'''
assert old in t, 'load anchor'
t = t.replace(old, new, 1)
print("ok: load isolation")

# 2) appendMissingDefaults 内部：解析用户配置失败就跳过补齐
old2 = '''            String defYaml = defaultConfigYaml();
            Map<String, Object> defaults = MiniYaml.parse(defYaml);
            Map<String, Object> userRoot = MiniYaml.parse(userText);
            Set<String> missing = ConfigDiff.missingPaths(defaults, userRoot);'''
new2 = '''            String defYaml = defaultConfigYaml();
            Map<String, Object> defaults = MiniYaml.parse(defYaml);
            Map<String, Object> userRoot;
            try {
                userRoot = MiniYaml.parse(userText);
            } catch (Exception e) {
                // 用户配置格式有问题 → 解析不了就无法判断「缺什么」，
                // 干脆不补（**绝不动用户的文件**），只记日志。
                LOGGER.warn("[配置] 现有配置格式无法解析，跳过差异更新（原文件未改动）");
                return;
            }
            Set<String> missing = ConfigDiff.missingPaths(defaults, userRoot);'''
assert old2 in t, 'inner anchor'
t = t.replace(old2, new2, 1)
print("ok: inner isolation")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
