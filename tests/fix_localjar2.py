# -*- coding: utf-8 -*-
"""本地 jar 检测加强：用 CodeSource URL 的多种形式 + JVM classpath 扫描。

真机（面板服）仍报「本地大小未知」→ localJarPath() 返回 null。
加强：
1. CodeSource URL 支持 jar:file:/path!/ 和 file:/path
2. 扫描 java.class.path 里的 keleserverlink jar
3. 扫描 cwd/mods 与 cwd/../mods
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t = io.open(P, encoding="utf-8").read()
o = t

start = t.find("    private static java.nio.file.Path localJarPath() {")
assert start > 0, "start"
# 找方法结束
j = t.find("{", start)
depth = 0
k = j
while k < len(t) and depth >= 0:
    if t[k] == '{':
        depth += 1
    elif t[k] == '}':
        depth -= 1
    k += 1

new = '''    private static java.nio.file.Path localJarPath() {
        // 1) CodeSource（支持 jar:file: URL —— 面板服 NeoForge classloader）
        try {
            java.security.CodeSource cs = UpdateChecker.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                String ext = cs.getLocation().toExternalForm();
                java.nio.file.Path p = pathFromJarUrl(ext);
                if (p != null && java.nio.file.Files.isRegularFile(p)) {
                    return p;
                }
            }
        } catch (Exception ignored) {
        }
        // 2) java.class.path（某些启动器把 mod jar 放进 classpath）
        try {
            String cp = System.getProperty("java.class.path", "");
            for (String entry : cp.split(java.io.File.pathSeparator)) {
                if (entry.toLowerCase().contains("keleserverlink")
                        && entry.toLowerCase().endsWith(".jar")) {
                    java.nio.file.Path p = java.nio.file.Paths.get(entry);
                    if (java.nio.file.Files.isRegularFile(p)) {
                        return p;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // 3) 兜底：扫描 mods/ 目录
        try {
            java.nio.file.Path cwd = java.nio.file.Paths.get("").toAbsolutePath();
            java.util.List<java.nio.file.Path> roots = new java.util.ArrayList<>();
            roots.add(cwd);
            if (cwd.getParent() != null) {
                roots.add(cwd.getParent());
            }
            for (java.nio.file.Path root : roots) {
                java.nio.file.Path mods = root.resolve("mods");
                if (!java.nio.file.Files.isDirectory(mods)) {
                    continue;
                }
                try (java.util.stream.Stream<java.nio.file.Path> s =
                             java.nio.file.Files.list(mods)) {
                    java.util.Optional<java.nio.file.Path> hit = s
                            .filter(p -> p.getFileName().toString().toLowerCase()
                                    .startsWith("keleserverlink-")
                                    && p.getFileName().toString().toLowerCase().endsWith(".jar"))
                            .filter(java.nio.file.Files::isRegularFile)
                            .findFirst();
                    if (hit.isPresent()) {
                        return hit.get();
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 把 CodeSource 的 URL 字符串转成 jar 文件路径。 */
    private static java.nio.file.Path pathFromJarUrl(String ext) {
        try {
            if (ext.startsWith("jar:")) {
                ext = ext.substring(4);
            }
            if (ext.startsWith("file:")) {
                int bang = ext.indexOf('!');
                if (bang > 0) {
                    ext = ext.substring(0, bang);
                }
                String path = java.net.URLDecoder.decode(
                        ext.substring(5), java.nio.charset.StandardCharsets.UTF_8);
                // Windows: /C:/path -> C:\\path
                if (path.length() > 2 && path.charAt(0) == '/'
                        && Character.isLetter(path.charAt(1)) && path.charAt(2) == ':') {
                    path = path.substring(1);
                }
                return java.nio.file.Paths.get(path);
            }
        } catch (Exception ignored) {
        }
        return null;
    }
'''
t = t[:start] + new + t[k:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
