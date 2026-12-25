package com.kele.serverlink;

import com.kele.serverlink.core.McBridge;
import com.kele.serverlink.core.ServerLinkCore;
import com.kele.serverlink.mc.LocalizedNames;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * NeoForge 1.21.1 入口：只做事件订阅，业务逻辑全在共享的
 * {@link ServerLinkCore}（common26 源码）—— 与 fabric-26.x 同构。
 *
 * <p>v1.0.5 起 1.21.1 与 26.x 共用同一份业务代码：
 * Telegram / Discord / 多通道 / test / setconfig / #状态版本行全量生效。
 */
@Mod(KeleServerLinkMod.MODID)
public final class KeleServerLinkMod {
    public static final String MODID = "keleserverlink";
    private static ServerLinkCore core;

    public KeleServerLinkMod(IEventBus modBus) {
        McBridge.set(new NeoForgeMcBridge());
        core = new ServerLinkCore();
        core.init();

        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(this::onServerChat);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLogin);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLogout);
        // 必须注册**具体子类**：AdvancementEvent 是抽象类，NeoForge 运行时
        // 对抽象事件类直接抛 IllegalArgumentException（真机验证抓到的，
        // 编译期无法发现 —— 泛型擦除后 addListener 只看 lambda 参数类型）
        NeoForge.EVENT_BUS.addListener(this::onAdvancementEarn);
        NeoForge.EVENT_BUS.addListener(this::onLivingDeath);
    }

    // ------------------------------------------------------------------ //
    // 生命周期
    // ------------------------------------------------------------------ //

    private void onServerStarted(ServerStartedEvent event) {
        core.onServerStarted(event.getServer());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        core.onServerStopping();
    }

    // ------------------------------------------------------------------ //
    // MC → QQ 消息事件
    // ------------------------------------------------------------------ //

    private void onServerChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        String text = event.getRawText();
        core.onServerChat(text == null ? "" : text,
                McBridge.get().profileName(player.getGameProfile()));
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        core.onPlayerLogin(McBridge.get().profileName(
                ((ServerPlayer) event.getEntity()).getGameProfile()));
    }

    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        core.onPlayerLogout(McBridge.get().profileName(
                ((ServerPlayer) event.getEntity()).getGameProfile()));
    }

    /** 玩家获得成就 → QQ（注册在具体子类 AdvancementEarnEvent 上）。 */
    private void onAdvancementEarn(AdvancementEvent.AdvancementEarnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var holder = event.getAdvancement();
        var display = holder.value().display().orElse(null);
        if (display == null) {
            return; // 无展示信息的进度（配方解锁等）不播报
        }
        LocalizedNames.ensureLoaded(player.getServer());
        String title = LocalizedNames.text(display.getTitle());
        String ns = "minecraft";
        try {
            ns = holder.id().getNamespace();
        } catch (Exception ignored) {
            // id 取不到就当原版
        }
        core.onAdvancement(McBridge.get().profileName(player.getGameProfile()), title, ns);
    }

    /** 玩家死亡 → QQ。 */
    private void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LocalizedNames.ensureLoaded(player.getServer());
        String deathText = LocalizedNames.text(
                event.getSource().getLocalizedDeathMessage(player));
        core.onDeath(McBridge.get().profileName(player.getGameProfile()), deathText);
    }

    // ------------------------------------------------------------------ //
    // 命令注册
    // ------------------------------------------------------------------ //

    private void onRegisterCommands(RegisterCommandsEvent event) {
        core.onRegisterCommands(event.getDispatcher());
    }

    public static ServerLinkCore core() {
        return core;
    }
}
