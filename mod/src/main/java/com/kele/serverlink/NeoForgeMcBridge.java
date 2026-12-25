package com.kele.serverlink;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** NeoForge 1.21.1 的版本适配实现。 */
public final class NeoForgeMcBridge extends McBridge {
    @Override
    public java.nio.file.Path dataDir(MinecraftServer server) {
        // 1.21.1 的 getServerDirectory() 已直接返回 Path
        return server.getServerDirectory();
    }

    @Override
    public long[] tickTimes(MinecraftServer server) {
        // 1.21.1：getTickTimesNanos() getter（与 26.x 相同，1.20.1 才是字段）
        return server.getTickTimesNanos();
    }

    @Override
    public String loader() {
        return "neoforge";
    }

    @Override
    public String mcVersion() {
        return "1.21.1";
    }

    @Override
    public com.mojang.brigadier.arguments.ArgumentType<String> wordArg() {
        // 1.21.1：命令树不校验 vanilla 参数包装，Brigadier 原生即可
        return com.mojang.brigadier.arguments.StringArgumentType.word();
    }

    @Override
    public String getStringArg(com.mojang.brigadier.context.CommandContext<?> ctx, String name) {
        return com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, name);
    }

    @Override
    public java.util.function.Predicate<net.minecraft.commands.CommandSourceStack> commandPermission() {
        // 1.21.1：requires 谓词不序列化，普通 lambda 即可（op 等级 2）
        return src -> src.hasPermission(2);
    }

    @Override
    public String profileName(Object profile) {
        // 1.21.1：GameProfile 是普通类，getName()
        return ((com.mojang.authlib.GameProfile) profile).getName();
    }

    @Override
    public net.minecraft.network.chat.ClickEvent openUrlEvent(String url) {
        // 1.21.1：老构造 ClickEvent(Action, url)
        return new net.minecraft.network.chat.ClickEvent(
                net.minecraft.network.chat.ClickEvent.Action.OPEN_URL, url);
    }

    @Override
    public net.minecraft.network.chat.HoverEvent showTextEvent(
            net.minecraft.network.chat.Component text) {
        // 1.21.1：老构造 HoverEvent(Action, value)
        return new net.minecraft.network.chat.HoverEvent(
                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, text);
    }

    @Override
    public java.util.Map<String, String> listLangResources(MinecraftServer server, String suffix) {
        // 1.21.1：资源 id 类型叫 ResourceLocation
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        try {
            var found = server.getResourceManager().listResources("lang",
                    loc -> loc.getPath().endsWith(suffix));
            for (var entry : found.entrySet()) {
                try (java.io.InputStream in = entry.getValue().open()) {
                    out.put(String.valueOf(entry.getKey()),
                            new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                    // 单个文件坏了不影响其它
                }
            }
        } catch (Exception ignored) {
            // 资源管理器不可用：返回空表
        }
        return out;
    }
}
