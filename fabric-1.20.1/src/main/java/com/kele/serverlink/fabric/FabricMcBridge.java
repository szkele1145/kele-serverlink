package com.kele.serverlink.fabric;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** Fabric 1.20.1 的版本适配实现。 */
public final class FabricMcBridge extends McBridge {
    @Override
    public java.nio.file.Path dataDir(MinecraftServer server) {
        // 1.20.1 的 getServerDirectory() 返回 java.io.File
        return server.getServerDirectory().toPath();
    }

    @Override
    public long[] tickTimes(MinecraftServer server) {
        // 1.20.1 MinecraftServer 有 public final long[] tickTimes
        return server.tickTimes;
    }

    @Override
    public String loader() {
        return "fabric";
    }

    @Override
    public String mcVersion() {
        return "1.20.1";
    }
}
