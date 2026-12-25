package com.kele.serverlink.fabric;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** Fabric 26.4 的版本适配实现。 */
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
        return "26.4";
    }

    @Override
    public com.mojang.brigadier.arguments.ArgumentType<String> wordArg() {
        // 26.4：命令树序列化要求 vanilla 包装参数
        return net.minecraft.commands.arguments.StringArgument.word();
    }

    @Override
    public com.mojang.brigadier.arguments.ArgumentType<String> greedyArg() {
        // 26.4：同 wordArg，贪婪匹配也要 vanilla 包装
        return net.minecraft.commands.arguments.StringArgument.greedyString();
    }

    @Override
    public String getStringArg(com.mojang.brigadier.context.CommandContext<?> ctx, String name) {
        return net.minecraft.commands.arguments.StringArgument.getString(ctx, name);
    }

    @Override
    public java.util.function.Predicate<net.minecraft.commands.CommandSourceStack> commandPermission() {
        // 26.4：谓词随命令树序列化，lambda 启动即崩，用 fabric 可序列化实现
        return net.fabricmc.fabric.api.permission.v1.PermissionPredicates.require(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("keleserverlink", "command"),
                net.minecraft.server.permissions.PermissionLevel.GAMEMASTERS);
    }

    @Override
    public String profileName(Object profile) {
        // 26.x：GameProfile 是 record，name() 直接可用
        return ((com.mojang.authlib.GameProfile) profile).name();
    }

    @Override
    public net.minecraft.network.chat.ClickEvent openUrlEvent(String url) {
        // 26.4：ClickEvent 是 record 实现类，OpenUrl 带 URI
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
