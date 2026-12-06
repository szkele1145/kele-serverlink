# -*- coding: utf-8 -*-
"""LocalizedNames：增加「扫描 mods 目录里的 jar」补充 mod 翻译。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\mc\LocalizedNames.java"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) ensureLoaded 里加 mods 扫描
old = '''        if (server != null && !serverLoaded) {
            serverLoaded = true;
            loadFromServer(server);
        }'''
new = '''        if (server != null && !serverLoaded) {
            serverLoaded = true;
            // 顺序：内置（原版）→ mods 目录里的各 mod → 服务端资源覆盖
            loadFromModsDir(server);
            loadFromServer(server);
        }'''
if old in t:
    t = t.replace(old, new, 1)
    print("ok: ensureLoaded order")
else:
    print("!! MISS: ensureLoaded")

# 2) 新增 loadFromModsDir（放在 loadFromServer 之前）
anchor = '''    /** 用服务端资源补充/覆盖（mod 自带语言文件、数据包等）。 */'''
impl = '''    /**
     * 扫描 {@code mods/} 目录下的所有 jar，读取其中的
     * {@code assets/<modid>/lang/zh_cn.json}。
     *
     * <p><b>为什么要自己扫</b>：mod 的翻译在各自 jar 里，而服务端的
     * {@code ResourceManager} 实测查不到这些 {@code assets/} 资源
     * （真机表现：mod 的成就/物品名一直是英文）。直接读 jar 最可靠，
     * 也不依赖任何加载器 API。
     *
     * <p>成本：只读 zip 条目，不加载类，几十个 mod 也就几十毫秒。
     */
    private static void loadFromModsDir(MinecraftServer server) {
        try {
            java.nio.file.Path modsDir = server.getServerDirectory().resolve("mods");
            if (!java.nio.file.Files.isDirectory(modsDir)) {
                return;
            }
            Map<String, String> merged = table == null
                    ? new java.util.HashMap<>() : new java.util.HashMap<>(table);
            int files = 0;
            java.util.List<java.nio.file.Path> jars;
            try (java.util.stream.Stream<java.nio.file.Path> s =
                         java.nio.file.Files.list(modsDir)) {
                jars = s.filter(p -> p.toString().toLowerCase().endsWith(".jar"))
                        .toList();
            }
            for (java.nio.file.Path jar : jars) {
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> entries =
                            zip.entries();
                    while (entries.hasMoreElements()) {
                        java.util.zip.ZipEntry e = entries.nextElement();
                        String name = e.getName();
                        if (!name.startsWith("assets/") || !name.endsWith("/lang/zh_cn.json")) {
                            continue;
                        }
                        try (InputStream in = zip.getInputStream(e)) {
                            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            @SuppressWarnings("unchecked")
                            Map<String, String> parsed = GSON.fromJson(text, Map.class);
                            if (parsed != null && !parsed.isEmpty()) {
                                merged.putAll(parsed);
                                files++;
                            }
                        } catch (Exception ignored) {
                            // 单个语言文件坏了不影响其它
                        }
                    }
                } catch (Exception ignored) {
                    // 非 zip / 读取失败：跳过
                }
            }
            if (files > 0) {
                table = merged;
                LOGGER.info("[本地化] 从 mods 目录补充 {} 个语言文件，合计 {} 条",
                        files, merged.size());
            }
        } catch (Exception e) {
            LOGGER.debug("[本地化] 扫描 mods 目录失败：{}", e.toString());
        }
    }

    /** 用服务端资源补充/覆盖（mod 自带语言文件、数据包等）。 */'''
if anchor in t:
    t = t.replace(anchor, impl, 1)
    print("ok: loadFromModsDir")
else:
    print("!! MISS: anchor")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
