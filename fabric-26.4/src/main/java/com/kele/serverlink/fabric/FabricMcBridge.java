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
}
