package com.kele.serverlink.mc;

import com.google.gson.Gson;
import com.kele.serverlink.util.KeleFileLog;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;

/**
 * 中文翻译查询（服务端侧）。
 *
 * <p><b>为什么需要它</b>：服务端跑的是 en_us —— {@code Component.getString()}
 * 永远返回英文。成就标题、死亡消息这类「来自语言文件」的文本转发到 QQ 时
 * 就会是英文（用户反馈「成就提示是英文的」「Aubegrise was slain by Piglin」）。
 *
 * <p>MC 服务端 jar 自带各 namespace 的 {@code lang/zh_cn.json}，这里通过
 * ResourceManager 读出来，按翻译 key 查中文。
 *
 * <h2>占位符处理</h2>
 * 死亡消息几乎都带参数（{@code %1$s was slain by %2$s}）。早期实现直接跳过
 * 含 {@code %} 的条目 → 死亡消息永远英文。现在做**参数格式化**，并且参数
 * 本身（如怪物名 {@code Piglin}）也递归翻译 → 「Aubegrise 被 猪灵 杀死了」。
 */
public final class LocalizedNames {

    private static final KeleFileLog LOGGER = KeleFileLog.get("Localized");
    private static final Gson GSON = new Gson();

    /** 递归深度上限：参数里嵌套 Component 时防止自引用死循环。 */
    private static final int MAX_DEPTH = 4;

    private static volatile Map<String, String> table;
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
            // 顺序：内置（原版）→ mods 目录里的各 mod → 服务端资源覆盖
            loadFromModsDir(server);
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

    /**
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
            java.nio.file.Path modsDir = com.kele.serverlink.core.McBridge.get().dataDir(server).resolve("mods");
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

    /** 组件优先中文（含参数格式化），否则用服务端渲染结果。 */
    public static String text(Component component) {
        return text(component, 0);
    }

    private static String text(Component component, int depth) {
        if (component == null) {
            return "";
        }
        if (depth > MAX_DEPTH) {
            return component.getString();
        }
        String zh = zhResolve(component, depth);
        return zh != null ? zh : component.getString();
    }

    /**
     * 解析成中文；无法解析时返回 {@code null}（调用方回退原文）。
     *
     * @param depth 递归深度（参数里的 Component 会再走一遍）
     */
    private static String zhResolve(Component component, int depth) {
        Map<String, String> t = table;
        if (t == null || component == null) {
            return null;
        }
        if (!(component.getContents() instanceof TranslatableContents tc)) {
            return null;
        }
        String key = tc.getKey();
        if (key == null || key.isEmpty()) {
            return null;
        }
        String fmt = t.get(key);
        if (fmt == null || fmt.isEmpty()) {
            return null;
        }
        Object[] args = tc.getArgs();
        if (args == null || args.length == 0) {
            return fmt.indexOf('%') >= 0 ? null : fmt;
        }
        String out = format(fmt, args, depth);
        // 格式化没干净（参数数量不匹配等）就回退原文，别把 %2$s 发出去
        if (out == null || out.indexOf('%') >= 0) {
            return null;
        }
        return out;
    }

    /**
     * 用 {@code args} 填充 {@code %1$s} 之类的占位符。
     *
     * <p>参数本身若也是 {@link Component}（死亡消息的怪物名、武器名），
     * 递归取中文 —— 否则会得到「Aubegrise 被 Piglin 杀死了」这种半中半英。
     */
    private static String format(String fmt, Object[] args, int depth) {
        String out = fmt;
        // 先处理带序号的 %n$s
        for (int i = 0; i < args.length; i++) {
            String val = renderArg(args[i], depth);
            out = out.replace("%" + (i + 1) + "$s", Matcher.quoteReplacement(val));
        }
        // 再按顺序处理不带序号的 %s
        if (out.indexOf("%s") >= 0) {
            for (Object arg : args) {
                String val = renderArg(arg, depth);
                int idx = out.indexOf("%s");
                if (idx < 0) {
                    break;
                }
                out = out.substring(0, idx) + val + out.substring(idx + 2);
            }
        }
        return out;
    }

    /** 渲染一个参数（Component 递归翻译，其它直接 toString）。 */
    private static String renderArg(Object arg, int depth) {
        if (arg == null) {
            return "";
        }
        if (arg instanceof Component c) {
            return text(c, depth + 1);
        }
        return String.valueOf(arg);
    }

    /** 取组件的中文文本；没有可用中文时返回 {@code null}。 */
    public static String zh(Component component) {
        return zhResolve(component, 0);
    }
}
