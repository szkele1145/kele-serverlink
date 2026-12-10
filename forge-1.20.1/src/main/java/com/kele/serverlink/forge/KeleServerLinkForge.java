package com.kele.serverlink.forge;

import com.kele.serverlink.core.McBridge;
import com.kele.serverlink.core.ServerLinkCore;
import com.kele.serverlink.mc.LocalizedNames;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AdvancementEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Forge 1.20.1 入口：只做事件订阅，业务逻辑全在共享的 {@link ServerLinkCore}。
 */
@Mod(ServerLinkCore.MODID)
public final class KeleServerLinkForge {
    private final ServerLinkCore core;

    public KeleServerLinkForge() {
        McBridge.set(new ForgeMcBridge());
        core = new ServerLinkCore();
        core.init();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        core.onServerStarted(event.getServer());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        core.onServerStopping();
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        core.onRegisterCommands(event.getDispatcher());
    }

    @SubscribeEvent
    public void onChat(ServerChatEvent event) {
        core.onServerChat(event.getRawText(), event.getPlayer().getGameProfile().getName());
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            core.onPlayerLogin(player.getGameProfile().getName());
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            core.onPlayerLogout(player.getGameProfile().getName());
        }
    }

    @SubscribeEvent
    public void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Advancement adv = event.getAdvancement();
        DisplayInfo display = adv.getDisplay();  // 1.20.1: 直接返回 DisplayInfo（可空）
        if (display == null) {
            return;
        }
        LocalizedNames.ensureLoaded(player.getServer());
        String title = LocalizedNames.text(display.getTitle());
        String ns = "minecraft";
        try {
            ns = adv.getId().getNamespace();
        } catch (Exception ignored) {
        }
        core.onAdvancement(player.getGameProfile().getName(), title, ns);
    }

    @SubscribeEvent
    public void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LocalizedNames.ensureLoaded(player.getServer());
        String deathText = LocalizedNames.text(
                event.getSource().getLocalizedDeathMessage(player));
        core.onDeath(player.getGameProfile().getName(), deathText);
    }
}
