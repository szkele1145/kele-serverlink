# -*- coding: utf-8 -*-
"""修 localJarPath：支持 jar:file: URL + mods/ 目录兜底扫描。

面板服的 NeoForge classloader 里 CodeSource.getLocation() 可能是
jar:file:/...!/ 形式，Paths.get() 直接失败 → 本地 MD5/大小拿不到 →
检查更新落到时间比较，误报「发现更新」（用户实测）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''    private static java.nio.file.Path localJarPath() {
        try {
            java.security.CodeSource cs = UpdateChecker.class.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) {
                return null;
            }
            java.nio.file.Path p = java.nio.file.Paths.get(cs.getLocation().toURI());
            return java.nio.file.Files.isRegularFile(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }'''

new = '''    private static java.nio.file.Path localJarPath() {
        try {
            java.security.CodeSource cs = UpdateChecker.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                java.net.URL loc = cs.getLocation();
                String ext = loc.toExternalForm();
                java.nio.file.Path p = null;
                if (ext.startsWith("jar:file:")) {
                    // 面板服 NeoForge classloader 常返回 jar:file:/path/to.jar!/
                    String inner = ext.substring("jar:file:".length());
                    int bang = inner.indexOf('!');
                    if (bang > 0) {
                        inner = inner.substring(0, bang);
                    }
                    p = java.nio.file.Paths.get(java.net.URI.create(inner));
                } else if ("file".equalsIgnoreCase(loc.getProtocol())) {
                    p = java.nio.file.Paths.get(loc.toURI());
                }
                if (p != null && java.nio.file.Files.isRegularFile(p)) {
                    return p;
                }
            }
        } catch (Exception ignored) {
            // 继续兜底
        }
        // **兜底：扫描 mods/ 目录**（路径优先当前工作目录，再往上找）
        try {
            java.util.List<java.nio.file.Path> roots = new java.util.ArrayList<>();
            java.nio.file.Path cwd = java.nio.file.Paths.get("").toAbsolutePath();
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
    }'''
assert old in t, "localJarPath anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
