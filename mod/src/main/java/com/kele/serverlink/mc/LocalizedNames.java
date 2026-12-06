package com.kele.serverlink.mc;

import com.google.gson.Gson;
import com.kele.serverlink.util.KeleFileLog;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.MinecraftServer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 中文翻译查询（服务端侧）。
 *
 * <p><b>为什么需要它</b>：服务端跑的是 en_us —— {@code Component.getString()}
 * 永远返回英文。成就标题、死亡消息这类「来自语言文件」的文本转发到 QQ 时
 * 就会是英文（用户反馈「成就提示是英文的」）。
 *
 * <p>MC 服务端 jar 自带 {@code assets/minecraft/lang/zh_cn.json}，这里通过
 * ResourceManager 读它，按翻译 key 查中文；查不到再回退到服务端渲染结果。
 *
 * <p>只处理**不含占位符**的条目：带 {@code %1$s} 之类的（死亡消息常常是）
 * 需要参数格式化，交给调用方回退到原渲染结果，避免把占位符直接发出去。
 */
public final class LocalizedNames {

    private static final KeleFileLog LOGGER = KeleFileLog.get("Localized");
    private static final Gson GSON = new Gson();

    private static volatile Map<String, String> table;
    private static volatile boolean loaded;

    private LocalizedNames() {
    }

    /** 首次调用时加载 zh_cn.json；失败只影响翻译，不影响播报。 */
    public static synchronized void ensureLoaded(MinecraftServer server) {
        if (loaded || server == null) {
            return;
        }
        loaded = true;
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
        }
    }

    /**
     * 取组件的中文文本；没有可用中文时返回 {@code null}（调用方回退到原文）。
     */
    public static String zh(Component component) {
        Map<String, String> t = table;
        if (t == null || component == null) {
            return null;
        }
        if (component.getContents() instanceof TranslatableContents tc) {
            String key = tc.getKey();
            if (key == null || key.isEmpty()) {
                return null;
            }
            String v = t.get(key);
            if (v == null || v.isEmpty()) {
                return null;
            }
            // 含占位符的条目需要参数格式化，这里不做（否则会把 %1$s 发出去）
            if (v.indexOf('%') >= 0) {
                return null;
            }
            return v;
        }
        return null;
    }

    /** 组件优先中文，否则用服务端渲染结果。 */
    public static String text(Component component) {
        if (component == null) {
            return "";
        }
        String zh = zh(component);
        return zh != null ? zh : component.getString();
    }
}
