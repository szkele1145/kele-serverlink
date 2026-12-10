package com.kele.serverlink.fabric.mixins;

import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 暴露 PlayerAdvancements 的私有 player 字段给成就 mixin。 */
@Mixin(PlayerAdvancements.class)
public interface PlayerAdvancementsAccessor {
    @Accessor("player")
    ServerPlayer getPlayer();
}
