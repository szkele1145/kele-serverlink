package com.kele.serverlink.fabric;

import com.kele.serverlink.core.McBridge;
import com.kele.serverlink.core.ServerLinkCore;
import com.kele.serverlink.mc.LocalizedNames;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * Fabric 26.4 入口：只做事件订阅，业务逻辑全在共享的 {@link ServerLinkCore}（common26 源码）。
 */
public final class KeleServerLinkFabric implements ModInitializer {
    public static final String MODID = "keleserverlink";
    private static ServerLinkCore core;

    @Override
    public void onInitialize() {
        McBridge.set(new FabricMcBridge());
        core = new ServerLinkCore();
        core.init();

        // 命令注册
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                core.onRegisterCommands(dispatcher));

        // 服启 / 服停
        ServerLifecycleEvents.SERVER_STARTED.register(core::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> core.onServerStopping());

        // 聊天 → QQ
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String raw = message.signedContent();
            core.onServerChat(raw == null ? message.decoratedContent().getString() : raw,
                    sender.getGameProfile().name());
        });

        // 玩家进出
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                core.onPlayerLogin(handler.player.getGameProfile().name()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                core.onPlayerLogout(handler.player.getGameProfile().name()));

        // 死亡 → QQ
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayer player)) {
                return;
            }
            LocalizedNames.ensureLoaded(player.level() instanceof net.minecraft.server.level.ServerLevel sl
                    ? sl.getServer() : null);
            String deathText = LocalizedNames.text(source.getLocalizedDeathMessage(player));
            core.onDeath(player.getGameProfile().name(), deathText);
        });

        // 成就 → QQ 通过 mixin 实现，见 AdvancementsMixin
    }

    public static ServerLinkCore core() {
        return core;
    }
}
