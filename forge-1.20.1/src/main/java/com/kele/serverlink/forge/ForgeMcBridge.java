package com.kele.serverlink.forge;

import com.kele.serverlink.core.McBridge;
import net.minecraft.server.MinecraftServer;

/** Forge 1.20.1 的版本适配实现。 */
public final class ForgeMcBridge extends McBridge {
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
        return "forge";
    }

    @Override
    public String mcVersion() {
        return "1.20.1";
    }
}
