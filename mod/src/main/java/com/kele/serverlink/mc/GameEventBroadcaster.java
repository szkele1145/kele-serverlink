package com.kele.serverlink.mc;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import com.kele.serverlink.util.Lang;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * MC 游戏事件播报（成就 / 死亡 → QQ）。
 *
 * <p>对应旧插件的 mg_event 系统（配 {@code mc_achievement} /
 * {@code mc_death} 开关）。
 *
 * <p><b>成就判定</b>：NeoForge 的 {@link AdvancementEvent} 有 Earn（获得
 * 进度）与 Progress（推进）两种 —— 旧插件播报的是「完成成就」，对应
 * {@code AdvancementProgressEvent} 且 criterion 完成、或带
 * {@code AdvancementType.GOAL/CHALLENGE} 的 Earn。这里用「进度事件 +
 * 全部 criteria 完成」判定，与游戏内弹窗一致。
 */
public final class GameEventBroadcaster {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/GameEvent");

    private final YamlConfig config;
    /** 播报回调（主类提供：走 notice_forward_groups）。 */
    private final Consumer<String> broadcaster;

    /** 播报回调接口（避免与 JDK Consumer 混淆，显式命名）。 */
    public interface Consumer<T> {
        void accept(T value);
    }

    public GameEventBroadcaster(YamlConfig config, Consumer<String> broadcaster) {
        this.config = config;
        this.broadcaster = broadcaster;
    }

    /** 玩家获得成就。 */
    public void onAdvancement(AdvancementEvent event) {
        if (!config.getBoolean("connector.minecraft.mc_achievement", true)) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 只播报「完成」类事件：Earn（拿到新进度）且带展示信息（弹窗的那种）
        if (!(event instanceof AdvancementEvent.AdvancementEarnEvent)) {
            return;
        }
        AdvancementHolder holder = event.getAdvancement();
        DisplayInfo display = holder.value().display().orElse(null);
        if (display == null) {
            return; // 无展示信息的进度（配方解锁等）不播报
        }
        // 服务端 locale 是 en_us，getString() 永远英文 → 先查 zh_cn
        LocalizedNames.ensureLoaded(player.getServer());
        String title = LocalizedNames.text(display.getTitle());
        String name = player.getGameProfile().getName();
        // 非原版成就带上 mod 标识：很多 mod 的成就名是「增强」「开始」这种
        // 短词，脱离 mod 上下文完全看不懂（用户实测：[增强] 不知道是什么）。
        String ns = "minecraft";
        try {
            ns = holder.id().getNamespace();
        } catch (Exception ignored) {
            // id 取不到就当原版
        }
        String suffix = "minecraft".equals(ns) ? "" : "（" + ns + "）";
        broadcast(name + Lang.t("k.145f4d8b80") + title + "]" + suffix);
    }

    /** 玩家死亡。 */
    public void onDeath(LivingDeathEvent event) {
        if (!config.getBoolean("connector.minecraft.mc_death", true)) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String name = player.getGameProfile().getName();
        Component deathMsg = event.getSource().getLocalizedDeathMessage(player);
        LocalizedNames.ensureLoaded(player.getServer());
        String text = deathMsg == null ? "" : LocalizedNames.text(deathMsg);
        // 死亡消息通常已含玩家名（"Steve 被..."），整条转发
        broadcast(text.isEmpty()
                ? "[broadcast] " + name + Lang.t("k.020e8cdcb4")
                : text);
    }

    /** 播报到通知群（过滤假人，与进出通知同规则）。 */
    private void broadcast(String message) {
        if (broadcaster != null) {
            broadcaster.accept(message);
        }
    }
}
