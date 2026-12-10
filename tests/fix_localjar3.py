# -*- coding: utf-8 -*-
"""在现有 localJarPath 里加 classpath 扫描兜底（最小改动）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 在「兜底：扫描 mods/ 目录」之前插入 classpath 扫描
anchor = '''        // **兜底：扫描 mods/ 目录**（路径优先当前工作目录，再往上找）'''
add = '''        // **兜底 2：java.class.path**（某些面板启动器把 mod jar 放进 classpath）
        try {
            String cp = System.getProperty("java.class.path", "");
            for (String entry : cp.split(java.io.File.pathSeparator)) {
                String low = entry.toLowerCase();
                if (low.contains("keleserverlink") && low.endsWith(".jar")) {
                    java.nio.file.Path cpj = java.nio.file.Paths.get(entry);
                    if (java.nio.file.Files.isRegularFile(cpj)) {
                        return cpj;
                    }
                }
            }
        } catch (Exception ignored) {
        }
''' + anchor

if anchor in t and "兜底 2：java.class.path" not in t:
    t = t.replace(anchor, add, 1)
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("added classpath fallback")
else:
    print("skip (exists or anchor missing)")
