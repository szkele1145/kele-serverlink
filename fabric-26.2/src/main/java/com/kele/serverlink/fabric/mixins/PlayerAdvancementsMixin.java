package com.kele.serverlink.fabric.mixins;

import com.kele.serverlink.fabric.KeleServerLinkFabric;
import com.kele.serverlink.core.ServerLinkCore;
import com.kele.serverlink.mc.LocalizedNames;
import net.minecraft.advancements.AdvancementHolder;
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
    private void onAward(AdvancementHolder holder, String criterionName,
                         CallbackInfoReturnable<Boolean> cir) {
        // 返回 false 表示这次没有新达成（已解锁过），不播报
        if (!cir.getReturnValue() || holder == null) {
            return;
        }
        ServerLinkCore core = KeleServerLinkFabric.core();
        if (core == null) {
            return;
        }
        // 26.x：Advancement 是 record，display() 返回 Optional<DisplayInfo>
        DisplayInfo display = holder.value().display().orElse(null);
        if (display == null) {
            return;
        }
        // 从 mixin 的 this 取 player（字段仍在）
        ServerPlayer player = ((PlayerAdvancementsAccessor) this).getPlayer();
        if (player == null) {
            return;
        }
        LocalizedNames.ensureLoaded(player.level() instanceof net.minecraft.server.level.ServerLevel sl
                ? sl.getServer() : null);
        String title = LocalizedNames.text(display.getTitle());
        String ns = "minecraft";
        try {
            ns = holder.id().getNamespace();
        } catch (Exception ignored) {
        }
        core.onAdvancement(player.getGameProfile().name(), title, ns);
    }
}
