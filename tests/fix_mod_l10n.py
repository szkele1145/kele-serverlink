# -*- coding: utf-8 -*-
"""LocalizedNames 改为加载所有 namespace 的 zh_cn.json（含 mod 的）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\mc\LocalizedNames.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


rep('''        loaded = true;
        try {
            ResourceLocation loc =
                    ResourceLocation.fromNamespaceAndPath("minecraft", "lang/zh_cn.json");
            var opt = server.getResourceManager().getResource(loc);
            if (opt.isEmpty()) {
                LOGGER.warn("[本地化] 服务端资源里没有 zh_cn.json，成就/死亡播报将保持英文");
                return;
            }
            try (InputStream in = opt.get().open()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                @SuppressWarnings("unchecked")
                Map<String, String> parsed = GSON.fromJson(text, Map.class);
                if (parsed != null && !parsed.isEmpty()) {
                    table = parsed;
                    LOGGER.info("[本地化] 已加载 zh_cn.json（{} 条）", parsed.size());
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[本地化] 加载 zh_cn.json 失败（保持英文）：{}", e.toString());
        }''',
    '''        loaded = true;
        try {
            // **必须遍历所有 namespace**：原版翻译在 minecraft:lang/zh_cn.json，
            // 而**每个 mod 的成就/物品/死亡消息**在自己 namespace 的语言文件里
            // （modid:lang/zh_cn.json）。只读 minecraft 那个的话，mod 成就永远
            // 是英文（用户反馈「模组的呢」）。
            Map<ResourceLocation, Resource> found = server.getResourceManager()
                    .listResources("lang", loc -> loc.getPath().endsWith("zh_cn.json"));
            Map<String, String> merged = new java.util.HashMap<>();
            int files = 0;
            for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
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
            if (merged.isEmpty()) {
                LOGGER.warn("[本地化] 没读到任何 zh_cn.json，成就/死亡播报将保持英文");
                return;
            }
            table = merged;
            LOGGER.info("[本地化] 已加载 {} 条中文翻译（来自 {} 个语言文件，含 mod）",
                    merged.size(), files);
        } catch (Exception e) {
            LOGGER.warn("[本地化] 加载语言文件失败（保持英文）：{}", e.toString());
        }''', "load all namespaces")

# 补 import
if "import net.minecraft.server.packs.resources.Resource;" not in t:
    t = t.replace("import net.minecraft.resources.ResourceLocation;",
                  "import net.minecraft.resources.ResourceLocation;\n"
                  "import net.minecraft.server.packs.resources.Resource;", 1)
    print("  ok: import Resource")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
