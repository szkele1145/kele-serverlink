package com.kele.serverlink.fabric;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** Fabric 26.3 的版本适配实现。 */
public final class FabricMcBridge extends McBridge {
    @Override
    public java.nio.file.Path dataDir(MinecraftServer server) {
        // 26.x 的 getServerDirectory() 直接返回 Path
        return server.getServerDirectory();
    }

    @Override
    public long[] tickTimes(MinecraftServer server) {
        // 26.x：字段没了，改用 getter
        return server.getTickTimesNanos();
    }

    @Override
    public String loader() {
        return "fabric";
    }

    @Override
    public String mcVersion() {
        return "26.3";
    }

    @Override
    public com.mojang.brigadier.arguments.ArgumentType<String> wordArg() {
        // 26.1-26.3：没有命令树序列化校验，用 Brigadier 原生参数
        return com.mojang.brigadier.arguments.StringArgumentType.word();
    }

    @Override
    public String getStringArg(com.mojang.brigadier.context.CommandContext<?> ctx, String name) {
        return com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, name);
    }

    @Override
    public java.util.function.Predicate<net.minecraft.commands.CommandSourceStack> commandPermission() {
        // 26.1-26.3：普通 lambda 即可（GAMEMASTER 权限集 ≈ op 等级 2）
        return src -> src.permissions().hasPermission(
                net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    @Override
    public String profileName(Object profile) {
        // 26.x：GameProfile 是 record，name() 直接可用
        return ((com.mojang.authlib.GameProfile) profile).name();
    }

    @Override
    public net.minecraft.network.chat.ClickEvent openUrlEvent(String url) {
        // 26.x：ClickEvent 是 record 实现类，OpenUrl 带 URI
        return new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(url));
    }

    @Override
    public net.minecraft.network.chat.HoverEvent showTextEvent(
            net.minecraft.network.chat.Component text) {
        return new net.minecraft.network.chat.HoverEvent.ShowText(text);
    }

    @Override
    public java.util.Map<String, String> listLangResources(MinecraftServer server, String suffix) {
        // 26.x：资源 id 类型叫 Identifier
        return listLangResourcesById(server, suffix,
                loc -> net.minecraft.resources.Identifier.class.cast(loc).getPath());
    }

    /** 公共实现：按资源类型收集 lang 文件内容（Identifier / ResourceLocation 通用）。 */
    private static java.util.Map<String, String> listLangResourcesById(
            MinecraftServer server, String suffix,
            java.util.function.Function<Object, String> pathOf) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        try {
            var found = server.getResourceManager().listResources("lang",
                    loc -> pathOf.apply(loc).endsWith(suffix));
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
