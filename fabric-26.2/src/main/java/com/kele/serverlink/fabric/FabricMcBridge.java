package com.kele.serverlink.fabric;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** Fabric 26.2 的版本适配实现。 */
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
        return "26.2";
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
}
