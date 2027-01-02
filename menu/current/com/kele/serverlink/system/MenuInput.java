package com.kele.serverlink.system;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.Slot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/** 仅处理版本相关的点击事件、调度和物品注册表。 */
final class MenuInput {
    static void later(MinecraftServer server, Runnable action) {
        server.schedule(new TickTask(server.getTickCount(), action));
    }

    static Item material(String id) {
        return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
    }

    abstract static class Chest extends ChestMenu {
        Chest(int id, Inventory inventory) {
            super(MenuType.GENERIC_9x6, id, inventory, new SimpleContainer(54), 6);
        }

        abstract void press(int slot);
        @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
        @Override public boolean canDragTo(Slot slot) { return false; }

        // Never invoke the vanilla inventory transaction, even for player slots or outside clicks.
        @Override public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (getCarried().isEmpty() && slot >= 0 && slot < 54 && button == 0 && type == ContainerInput.PICKUP) press(slot);
            sendAllDataToRemote();
        }
    }

    abstract static class Anvil extends AnvilMenu {
        Anvil(int id, Inventory inventory) {
            super(id, inventory, ContainerLevelAccess.NULL);
        }

        abstract void submit();
        abstract void resync();
        @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
        @Override public boolean canDragTo(Slot slot) { return false; }

        // Never invoke the vanilla inventory transaction, even for player slots or outside clicks.
        @Override public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (getCarried().isEmpty() && slot == 2 && button == 0 && type == ContainerInput.PICKUP) submit();
            resync();
        }
    }
}
