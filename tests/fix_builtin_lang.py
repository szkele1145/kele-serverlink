# -*- coding: utf-8 -*-
"""LocalizedNames：改为「内置精简表优先 + 服务端资源补充」。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\mc\LocalizedNames.java"

t = io.open(P, encoding="utf-8").read()

start = t.find("    private static volatile Map<String, String> table;")
end = t.find("    /** 组件优先中文（含参数格式化），否则用服务端渲染结果。 */")
assert start > 0 and end > start, "anchors"

new_block = '''    private static volatile Map<String, String> table;
    /** 内置精简表是否已加载。 */
    private static volatile boolean builtinLoaded;
    /** 服务端资源是否已尝试加载。 */
    private static volatile boolean serverLoaded;

    private LocalizedNames() {
    }

    /**
     * 加载翻译。
     *
     * <p><b>必须先加载内置表</b>：原版语言文件在**客户端** assets 里，
     * 服务端 {@code ResourceManager} 通常查不到 {@code lang/zh_cn.json}
     * （真机表现：成就/死亡消息一直是英文）。所以 mod 内置了一份精简表
     * （advancements / death / entity / item 等，约 3000 条），
     * 再用服务端资源（mod 自己的语言文件、数据包）补充覆盖。
     */
    public static synchronized void ensureLoaded(MinecraftServer server) {
        if (!builtinLoaded) {
            builtinLoaded = true;
            loadBuiltin();
        }
        if (server != null && !serverLoaded) {
            serverLoaded = true;
            loadFromServer(server);
        }
    }

    /** 加载 jar 内的精简中文表。 */
    private static void loadBuiltin() {
        try (InputStream in = LocalizedNames.class
                .getResourceAsStream("/keleserverlink/zh_cn.json")) {
            if (in == null) {
                LOGGER.warn("[本地化] 内置中文表缺失（jar 未打包 zh_cn.json）");
                return;
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            @SuppressWarnings("unchecked")
            Map<String, String> parsed = GSON.fromJson(text, Map.class);
            if (parsed != null && !parsed.isEmpty()) {
                table = new java.util.HashMap<>(parsed);
                LOGGER.info("[本地化] 已加载内置中文表 {} 条", parsed.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[本地化] 内置中文表加载失败：{}", e.toString());
        }
    }

    /** 用服务端资源补充/覆盖（mod 自带语言文件、数据包等）。 */
    private static void loadFromServer(MinecraftServer server) {
        try {
            Map<net.minecraft.resources.ResourceLocation,
                    net.minecraft.server.packs.resources.Resource> found =
                    server.getResourceManager().listResources("lang",
                            loc -> loc.getPath().endsWith("zh_cn.json"));
            if (found.isEmpty()) {
                LOGGER.debug("[本地化] 服务端资源里没有 zh_cn.json（已用内置表，正常）");
                return;
            }
            Map<String, String> merged = table == null
                    ? new java.util.HashMap<>() : new java.util.HashMap<>(table);
            int files = 0;
            for (Map.Entry<net.minecraft.resources.ResourceLocation,
                    net.minecraft.server.packs.resources.Resource> entry : found.entrySet()) {
                try (InputStream in = entry.getValue().open()) {
                    String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    @SuppressWarnings("unchecked")
                    Map<String, String> parsed = GSON.fromJson(text, Map.class);
                    if (parsed != null && !parsed.isEmpty()) {
                        merged.putAll(parsed);
                        files++;
                    }
                } catch (Exception e) {
                    LOGGER.debug("[本地化] 跳过 {}（读取失败：{}）",
                            entry.getKey(), e.toString());
                }
            }
            if (files > 0) {
                table = merged;
                LOGGER.info("[本地化] 服务端补充 {} 个语言文件，合计 {} 条",
                        files, merged.size());
            }
        } catch (Exception e) {
            LOGGER.debug("[本地化] 读取服务端语言文件失败：{}", e.toString());
        }
    }

'''
t = t[:start] + new_block + t[end:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("LocalizedNames rewritten (builtin-first)")
