package com.kele.serverlink.system;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.List;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;

final class MenuItems {
    static ItemStack make(Item item, Component title, List<Component> lore) {
        ItemStack stack = new ItemStack(item);
        stack.setHoverName(title);
        if (!lore.isEmpty()) {
            ListTag lines = new ListTag();
            for (Component line : lore) lines.add(StringTag.valueOf(Component.Serializer.toJson(line)));
            stack.getOrCreateTagElement("display").put("Lore", lines);
        }
        return stack;
    }
}
