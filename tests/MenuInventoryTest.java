package com.kele.serverlink.system;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MenuInventoryTest {
    // Test with the mapped Minecraft classes, without launching a client or opening a world.
    static Inventory inventory() throws Exception {
        var ctor = Inventory.class.getConstructors()[0];
        if (ctor.getParameterCount()==1) return (Inventory)ctor.newInstance(new Object[]{null});
        return (Inventory)ctor.newInstance(null, ctor.getParameterTypes()[1].getConstructor().newInstance());
    }
    static int checks;
    static void clicks(AbstractContainerMenu menu, int limit, boolean accept) throws Exception {
        var click = Arrays.stream(menu.getClass().getMethods()).filter(m -> m.getName().equals("clicked")).findFirst().orElseThrow();
        Object[] kinds = click.getParameterTypes()[2].getEnumConstants();
        for (Object kind : kinds) for (int button : new int[]{0,1,2,8,40}) {
            boolean left = kind.toString().equals("PICKUP") && button==0;
            if (accept != left) continue;
            for (int i=-2; i<limit+36; i++) {
                int slot = i==-2 ? -999 : i;
                click.invoke(menu,slot,button,kind,null);
                checks++;
            }
        }
    }
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        // Standalone tests have no mod discovery or world loader to initialize the registries.
        try {
            Class<?> mods = Class.forName("net.neoforged.fml.loading.LoadingModList");
            if (mods.getMethod("get").invoke(null) == null)
                mods.getMethod("of",List.class,List.class,List.class,List.class,java.util.Map.class)
                    .invoke(null,List.of(),List.of(),List.of(),List.of(),java.util.Map.of());
        } catch (ClassNotFoundException otherLoader) {}
        Bootstrap.bootStrap();
        try {
            Class<?> pending = Class.forName("net.minecraft.core.component.DataComponentInitializers$PendingComponents");
            Object init = Class.forName("net.minecraft.core.registries.BuiltInRegistries").getField("DATA_COMPONENT_INITIALIZERS").get(null);
            Class<?> registries = Class.forName("net.minecraft.data.registries.VanillaRegistries");
            Object lookup;
            try { lookup = registries.getMethod("createWorldLookup").invoke(null); }
            catch (NoSuchMethodException older) { lookup = registries.getMethod("createLookup").invoke(null); }
            var build = init.getClass().getMethod("build",Class.forName("net.minecraft.core.HolderLookup$Provider"));
            for (Object bindings : (List<?>)build.invoke(init,lookup)) pending.getMethod("apply").invoke(bindings);
        } catch (ClassNotFoundException older) {}
        for (String key : List.of("lime_concrete","red_concrete","yellow_concrete","blue_concrete","gray_stained_glass_pane"))
            assert MenuInput.material(key)!=null && MenuInput.material(key)!=Items.AIR : key;
        var inv = inventory();
        var diamonds = new ItemStack(Items.DIAMOND, 17);
        inv.setItem(0,diamonds);
        List<Integer> pressed = new ArrayList<>();
        var chest = new MenuInput.Chest(1,inv) {
            @Override void press(int slot) { pressed.add(slot); }
        };
        var icon = new ItemStack(Items.PAPER);
        chest.getSlot(10).set(icon);
        var cursor = new ItemStack(Items.APPLE,3);
        chest.setCarried(cursor);
        clicks(chest,54,false);
        clicks(chest,54,true);
        assert pressed.isEmpty() && chest.getCarried()==cursor && cursor.getCount()==3;
        chest.setCarried(ItemStack.EMPTY);
        clicks(chest,54,false);
        assert pressed.isEmpty();
        clicks(chest,54,true);
        assert pressed.size()==54;
        assert chest.quickMoveStack(null,10).isEmpty() && chest.quickMoveStack(null,81).isEmpty();
        assert chest.getSlot(10).getItem()==icon && chest.getCarried().isEmpty();
        assert inv.getItem(0)==diamonds && diamonds.getCount()==17;
        for (int i=0;i<28;i++) assert MenuSystem.cell(i)==10+i/7*9+i%7;
        chest.removed(null);
        List<String> submitted = new ArrayList<>();
        var form = new MenuSystem.Form(2,inv,()->{}, "old",submitted::add);
        assert form.setItemName("新内容");
        assert !form.setItemName("x".repeat(51));
        assert form.getCost()==0;
        form.setCarried(cursor);
        clicks(form,3,true);
        assert submitted.isEmpty() && form.getCarried()==cursor && cursor.getCount()==3;
        form.setCarried(ItemStack.EMPTY);
        clicks(form,3,false);
        assert submitted.isEmpty();
        assert form.getSlot(0).getItem().getHoverName().getString().equals("新内容");
        assert !form.canDragTo(form.getSlot(0)) && !chest.canDragTo(chest.getSlot(0));
        assert form.quickMoveStack(null,0).isEmpty() && form.quickMoveStack(null,2).isEmpty();
        assert form.getSlot(0).hasItem() && form.getSlot(2).hasItem() && !form.getSlot(1).hasItem();
        clicks(form,3,true);
        clicks(form,3,true);
        assert submitted.equals(List.of("新内容"));
        form.removed(null);
        var cancelled = new MenuSystem.Form(3,inv,()->{},"",submitted::add);
        cancelled.setItemName("取消");
        cancelled.removed(null);
        for (int i=0;i<3;i++) assert !form.getSlot(i).hasItem() && !cancelled.getSlot(i).hasItem();
        assert submitted.size()==1 && form.getCarried().isEmpty();
        assert inv.getItem(0)==diamonds && diamonds.getCount()==17;
        for (int i=1;i<36;i++) assert inv.getItem(i).isEmpty();
        System.out.println("PASS menu inventory, "+checks+" clicks, close/cancel, single submission");
    }
}
