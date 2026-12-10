package com.kele.serverlink.fabric.mixins;

import com.kele.serverlink.fabric.KeleServerLinkFabric;
import com.kele.serverlink.core.ServerLinkCore;
import com.kele.serverlink.mc.LocalizedNames;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Fabric API 无成就回调 —— 注入 PlayerAdvancements.award 捕获成就达成。 */
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementsMixin {
    @Inject(method = "award", at = @At("RETURN"))
    private void onAward(Advancement advancement, String criterionName,
                         CallbackInfoReturnable<Boolean> cir) {
        // 返回 false 表示这次没有新达成（已解锁过），不播报
        if (!cir.getReturnValue()) {
            return;
        }
        ServerLinkCore core = KeleServerLinkFabric.core();
        if (core == null) {
            return;
        }
        DisplayInfo display = advancement.getDisplay();
        if (display == null) {
            return;
        }
        // 从 mixin 的 this 取 player（@Accessor 注入的字段）
        ServerPlayer player = ((PlayerAdvancementsAccessor) this).getPlayer();
        if (player == null) {
            return;
        }
        LocalizedNames.ensureLoaded(player.getServer());
        String title = LocalizedNames.text(display.getTitle());
        String ns = "minecraft";
        try {
            ns = advancement.getId().getNamespace();
        } catch (Exception ignored) {
        }
        core.onAdvancement(player.getGameProfile().getName(), title, ns);
    }
}
