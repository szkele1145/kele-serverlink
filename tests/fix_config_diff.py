# -*- coding: utf-8 -*-
"""YamlConfig：加载时自动补齐缺失的新配置项（保留用户注释）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

t = io.open(P, encoding="utf-8").read()
o = t

old = '''        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        lastModified = Files.getLastModifiedTime(file).getTime();
    }'''

# 先确认实际代码形态
if old not in t:
    # 可能是 getMillis()
    import re
    m = re.search(r'        String text = Files\.readString\(file, StandardCharsets\.UTF_8\);\n        root = MiniYaml\.parse\(text\);\n        lastModified = Files\.getLastModifiedTime\(file\)\.\w+\(\);\n    \}', t)
    if m:
        old = m.group(0)
    else:
        print("!! MISS load anchor")
        print(t[t.find("String text = Files.readString"):t.find("String text = Files.readString") + 260])

if old in t:
    new = old.replace(
        "    }",
        '''    }

    /**
     * 配置差异更新：把「新版默认配置里有、用户现有配置里没有」的项
     * **追加**到用户文件末尾。
     *
     * <p><b>为什么不能直接 save()</b>：{@link #save()} 用
     * {@code MiniYaml.dump(root)} 重写整个文件，只输出数据、**丢掉全部注释**
     * —— 用户 config.yml 里全是自己写的说明和调好的参数，重写一次就全没了。
     *
     * <p>所以这里只做「追加」：
     * <ul>
     *   <li>原文件内容一个字不动（注释、格式、用户改过的值全保留）</li>
     *   <li>缺失项连同默认模板里的说明注释一起追加到末尾</li>
     *   <li>追加前先备份成 config.yml.bak</li>
     * </ul>
     * 用户改过的值不会被覆盖（只有「完全没有的键」才会被补）。
     */
    private void appendMissingDefaults(String userText) {
        try {
            String defYaml = defaultConfigYaml();
            Map<String, Object> defaults = MiniYaml.parse(defYaml);
            Map<String, Object> userRoot = MiniYaml.parse(userText);
            Set<String> missing = ConfigDiff.missingPaths(defaults, userRoot);
            if (missing.isEmpty()) {
                return;
            }
            String block = ConfigDiff.renderBlock(defYaml, missing);
            if (block == null || block.trim().isEmpty()) {
                return;
            }
            // 备份（只留一份 .bak，与 save() 行为一致）
            try {
                Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) {
                // 备份失败不阻断补齐
            }
            StringBuilder sb = new StringBuilder(userText);
            if (!sb.toString().endsWith("\\n")) {
                sb.append('\\n');
            }
            sb.append("\\n").append("# ============================================================\\n");
            sb.append("# 以下为新版本新增的配置项（自动补齐，日期：")
                    .append(java.time.LocalDateTime.now().toString().replace('T', ' '))
                    .append("）\\n");
            sb.append("# 原有内容与注释未被改动\\n");
            sb.append("# ============================================================\\n");
            sb.append(block);
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            // 重新解析，让内存状态与文件一致
            root = MiniYaml.parse(sb.toString());
            LOGGER.info("[配置] 检测到 {} 个新配置项，已自动补齐（详见 config.yml 末尾）",
                    missing.size());
        } catch (Exception e) {
            LOGGER.warn("[配置] 自动补齐新配置项失败（不影响启动）：{}", e.toString());
        }
    }''')
    t = t.replace(old, new, 1)
    print("ok: appendMissingDefaults added")

# 在 load() 里调用
old2 = '''        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);'''
new2 = '''        String text = Files.readString(file, StandardCharsets.UTF_8);
        root = MiniYaml.parse(text);
        // 配置差异更新：补齐新版新增的项（保留用户注释与已改的值）
        appendMissingDefaults(text);'''
if old2 in t and "appendMissingDefaults(text);" not in t:
    t = t.replace(old2, new2, 1)
    print("ok: load calls appendMissingDefaults")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
