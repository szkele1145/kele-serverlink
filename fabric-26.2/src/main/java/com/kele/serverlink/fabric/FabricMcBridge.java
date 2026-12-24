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
}
