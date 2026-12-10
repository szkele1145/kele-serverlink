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
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * Fabric 1.20.1 入口：只做事件订阅，业务逻辑全在共享的 {@link ServerLinkCore}。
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

        // 聊天 → QQ（PlayerChatMessage.signedContent() 对应 NeoForge 的 getRawText()）
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) ->
                core.onServerChat(message.signedContent(), sender.getGameProfile().getName()));

        // 玩家进出
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                core.onPlayerLogin(handler.player.getGameProfile().getName()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                core.onPlayerLogout(handler.player.getGameProfile().getName()));

        // 死亡 → QQ
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayer player)) {
                return;
            }
            LocalizedNames.ensureLoaded(player.getServer());
            String deathText = LocalizedNames.text(source.getLocalizedDeathMessage(player));
            core.onDeath(player.getGameProfile().getName(), deathText);
        });

        // 成就 → QQ 通过 mixin 实现（Fabric API 无成就回调），见 AdvancementsMixin
    }

    public static ServerLinkCore core() {
        return core;
    }
}
