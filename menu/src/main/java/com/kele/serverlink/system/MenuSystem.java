package com.kele.serverlink.system;

import com.kele.serverlink.command.CommandSystem.Context;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.core.McBridge;
import com.kele.serverlink.whitelist.WhitelistManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.kele.serverlink.system.MenuInput.material;

/** Server-only UI. Button callbacks and player access always run on the server thread. */
public final class MenuSystem {
    private final MenuConfig settings;
    private final Runnable reload;
    private final Community community;
    private final WhitelistManager whitelist;
    private final MinecraftServer server;
    private final Executor reportIO;

    public MenuSystem(YamlConfig config, Runnable reload, Community community,
                      WhitelistManager whitelist, MinecraftServer server, Executor reportIO) {
        this.settings = new MenuConfig(config);
        this.reload = reload;
        this.community = community;
        this.whitelist = whitelist;
        this.server = server;
        this.reportIO = reportIO;
    }

    private boolean active(ServerPlayer p, AbstractContainerMenu screen) {
        if (!server.isRunning() || p.containerMenu != screen || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        if (p.isAlive() && !p.isSpectator() && McBridge.get().commandPermission().test(p.createCommandSourceStack())) return true;
        p.closeContainer();
        return false;
    }

    private static void message(ServerPlayer p, String text, boolean ok) {
        p.sendSystemMessage(Component.literal(text).withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    private static String shorten(String text, int max) {
        return text.codePointCount(0, text.length()) <= max ? text : text.substring(0, text.offsetByCodePoints(0, max-1)) + "…";
    }

    private static List<Component> lines(String... notes) {
        List<Component> result = new ArrayList<>();
        for (String note : notes) {
            String s = note.replaceAll("[\\p{Cntrl}§]", " ");
            while (!s.isEmpty() && result.size() < 32) {
                int end = s.offsetByCodePoints(0, Math.min(26, s.codePointCount(0, s.length())));
                result.add(Component.literal(s.substring(0, end)).withStyle(ChatFormatting.GRAY));
                s = s.substring(end);
            }
        }
        return result;
    }

    private final class Panel extends MenuInput.Chest {
        private final Runnable[] actions = new Runnable[54];
        private final ServerPlayer owner;
        private boolean pending;

        Panel(int id, Inventory inventory, ServerPlayer owner) {
            super(id, inventory);
            this.owner = owner;
            ItemStack border = MenuItems.make(material("gray_stained_glass_pane"), Component.literal(" "), List.of());
            for (int i = 0; i < 54; i++) {
                if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) getSlot(i).set(border.copy());
            }
        }

        void button(int slot, Item item, String name, Runnable action, String... notes) {
            actions[slot] = action;
            getSlot(slot).set(MenuItems.make(item, Component.literal(name).withStyle(
                    action == null ? ChatFormatting.GRAY : ChatFormatting.AQUA), lines(notes)));
        }

        void back(Runnable action) { button(49, Items.ARROW, "返回上一级", action); }

        @Override void press(int slot) {
            Runnable action = actions[slot];
            if (pending || action == null || !getCarried().isEmpty()) return;
            pending = true;
            MenuInput.later(server, () -> {
                if (!active(owner, this)) return;
                try { action.run(); }
                finally { pending = false; }
            });
        }
    }

    private void panel(ServerPlayer p, String title, Consumer<Panel> build) {
        p.openMenu(new SimpleMenuProvider((id, inv, owner) -> {
            Panel view = new Panel(id, inv, p);
            build.accept(view);
            return view;
        }, Component.literal(title)));
    }

    static final class Form extends MenuInput.Anvil {
        private final Runnable resetCost;
        private final Consumer<String> callback;
        private String text;
        private boolean submitted;

        Form(int id, Inventory inventory, Runnable resetCost, String initial, Consumer<String> callback) {
            super(id, inventory);
            this.resetCost = resetCost;
            this.callback = callback;
            text = initial;
            getSlot(0).set(MenuItems.make(Items.PAPER, Component.literal(initial), List.of()));
            createResult();
        }

        @Override public void createResult() {
            if (text == null) return;
            setData(0, 0);
            getSlot(2).set(MenuItems.make(Items.EMERALD, Component.literal("确认提交").withStyle(ChatFormatting.GREEN),
                    lines(text.isEmpty() ? "（空值）" : text, "左键确认 · Esc 取消", "不消耗物品和经验")));
        }

        @Override public boolean setItemName(String name) {
            if (submitted || text == null || !MenuConfig.validText(name)) return false;
            text = name;
            createResult();
            broadcastChanges();
            // Clients recalculate a local rename cost. Reset only the cost, never the text field.
            resetCost.run();
            return true;
        }

        @Override void resync() {
            // Full slot updates also repopulate the client's name box. Keep the draft on blocked clicks.
            if (!submitted && text != null) getSlot(0).set(MenuItems.make(Items.PAPER, Component.literal(text), List.of()));
            sendAllDataToRemote();
        }

        @Override void submit() {
            if (submitted || !getCarried().isEmpty() || !getSlot(2).hasItem()) return;
            submitted = true;
            callback.accept(text);
        }

        @Override public void removed(Player player) {
            submitted = true;
            text = null;
            for (int i = 0; i < 3; i++) getSlot(i).set(ItemStack.EMPTY);
            super.removed(player);
        }
    }

    private void input(ServerPlayer p, String title, String initial, Consumer<String> callback) {
        p.openMenu(new SimpleMenuProvider((id, inv, owner) -> new Form(id, inv,
                () -> p.connection.send(new ClientboundContainerSetDataPacket(id, 0, 0)), initial, text -> {
                    var screen = p.containerMenu;
                    MenuInput.later(server, () -> {
                        if (active(p, screen)) callback.accept(text);
                    });
                }), Component.literal(shorten(title, 20))));
    }

    static int cell(int index) { return 10 + index / 7 * 9 + index % 7; }

    private void page(ServerPlayer p, String title, int count, int requested, IntConsumer jump,
                      Runnable back, Consumer<Panel> fill) {
        int pages = Math.max(1, (count + 27) / 28);
        int current = Math.max(0, Math.min(requested, pages - 1));
        if (current != requested) { jump.accept(current); return; }
        panel(p, shorten(title, 18) + "  " + (current + 1) + "/" + pages, view -> {
            if (count == 0) view.button(22, Items.PAPER, "暂无条目", null);
            if (current > 0) view.button(47, Items.ARROW, "上一页", () -> jump.accept(current - 1));
            if (current + 1 < pages) view.button(51, Items.ARROW, "下一页", () -> jump.accept(current + 1));
            view.back(back);
            fill.accept(view);
        });
    }

    public void openMain(ServerPlayer p) {
        if (!active(p, p.containerMenu)) return;
        panel(p, "可乐的 ServerLink · 管理", v -> {
            v.button(20, Items.COMPARATOR, "配置文件", () -> config(p, "", 0, () -> openMain(p)),
                    "按 config.yml 层级浏览", "混凝土切换选项，铁砧输入新值");
            v.button(22, Items.WRITABLE_BOOK, "反馈与举报", () -> tickets(p), "查看、回复和结单");
            v.button(24, Items.PLAYER_HEAD, "白名单", () -> members(p, 0), "查看、添加和移除玩家");
            v.button(49, Items.BARRIER, "关闭", p::closeContainer);
        });
    }

    private void config(ServerPlayer p, String prefix, int page, Runnable back) {
        var nodes = settings.children(prefix);
        String title = prefix.isEmpty() ? "config.yml" : prefix.substring(prefix.lastIndexOf('.') + 1);
        Runnable refresh = () -> config(p, prefix, page, back);
        page(p, title, nodes.size(), page, n -> config(p, prefix, n, back), back, v -> {
            for (int i = 0; i < 28 && page*28+i < nodes.size(); i++) {
                MenuConfig.Node node = nodes.get(page*28+i);
                String key = node.key(), path = node.path();
                int slot = cell(i);
                switch (node.kind()) {
                    case FOLDER -> v.button(slot, Items.CHEST, key + "  ›", () -> config(p, path, 0, refresh), path, node.help(), "左键进入子菜单");
                    case LOCKED -> v.button(slot, Items.BARRIER, key, null, path, "请在配置文件中编辑");
                    case SWITCH, CHOICE -> {
                        String value = node.kind() == MenuConfig.Kind.SWITCH ? String.valueOf(!((Boolean) node.next())) : node.value().toString();
                        v.button(slot, material(node.color()), key + " · " + value,
                                () -> save(p, node, "", -1, refresh), path, node.help(), "左键切换为 " + node.next() + " 并保存");
                    }
                    case INPUT -> {
                        String value = node.value().toString();
                        v.button(slot, node.value() instanceof Number ? Items.PAPER : Items.NAME_TAG, key,
                                () -> input(p, key, value, s -> save(p, node, s, -1, refresh)),
                                path, node.help(), "当前值  " + (value.isEmpty() ? "（空）" : value), "左键打开铁砧，点击右侧绿宝石保存");
                    }
                    case LIST -> v.button(slot, Items.WRITABLE_BOOK, key + " · " + ((List<?>) node.value()).size() + " 项",
                            () -> entries(p, path, 0, refresh), path, node.help(), "左键逐条编辑");
                }
            }
        });
    }

    private void entries(ServerPlayer p, String path, int page, Runnable back) {
        var node = settings.node(path);
        if (node.kind() != MenuConfig.Kind.LIST) { back.run(); return; }
        var list = (List<?>) node.value();
        Runnable refresh = () -> entries(p, path, page, back);
        page(p, node.key(), list.size(), page, n -> entries(p, path, n, back), back, v -> {
            v.button(4, Items.EMERALD, "添加一项", () -> input(p, "添加一项", "", s -> save(p, node, s, -1, refresh)));
            for (int i = 0; i < 28 && page*28+i < list.size(); i++) {
                int index = page*28+i;
                String value = list.get(index).toString();
                boolean edit = MenuConfig.validText(value);
                v.button(cell(i), edit ? Items.NAME_TAG : Items.BARRIER, shorten(value, 24),
                        edit ? () -> input(p, "编辑 · 清空可删除", value, s -> save(p, node, s, index, refresh)) : null,
                        value, edit ? "左键编辑，清空并确认可删除" : "超长内容请在文件中编辑");
            }
        });
    }

    private void save(ServerPlayer p, MenuConfig.Node node, String text, int index, Runnable refresh) {
        try {
            if (!settings.save(node, text, index)) {
                message(p, "配置已变化，请检查文件并重载后重试", false);
            } else {
                try {
                    reload.run();
                    message(p, "已保存并重载 " + node.path(), true);
                } catch (RuntimeException e) { message(p, "已保存，但重载失败，请检查日志", false); }
            }
        } catch (IllegalArgumentException e) { message(p, e.getMessage(), false); }
        catch (IOException e) { message(p, "无法保存，请检查配置格式和写入权限", false); }
        refresh.run();
    }

    private void tickets(ServerPlayer p) {
        panel(p, "反馈与举报", v -> {
            int i = 0;
            for (String filter : List.of("待处理", "已回复", "已结单", "全部")) {
                v.button(19 + 2*i++, Items.BOOK, filter, () -> ticketPage(p, filter, 0));
            }
            v.back(() -> openMain(p));
        });
    }

    private void ticketPage(ServerPlayer p, String filter, int page) {
        var screen = p.containerMenu;
        reportIO.execute(() -> {
            List<Community.Entry> rows;
            try { rows = community.tickets(filter); }
            catch (IOException | RuntimeException e) {
                server.execute(() -> {
                    if (active(p, screen)) { message(p, "工单读取失败", false); tickets(p); }
                });
                return;
            }
            server.execute(() -> {
                if (!active(p, screen)) return;
                Runnable refresh = () -> ticketPage(p, filter, page);
                page(p, "工单 · " + filter, rows.size(), page, n -> ticketPage(p, filter, n), () -> tickets(p), v -> {
                    for (int i = 0; i < 28 && page*28+i < rows.size(); i++) {
                        var t = rows.get(page*28+i);
                        v.button(cell(i), Items.BOOK, t.kind() + " · " + shorten(t.sender(), 20),
                                () -> detail(p, t, refresh), t.id() + " · " + t.state(), shorten(t.body(), 78), "左键查看详情");
                    }
                });
            });
        });
    }

    private void detail(ServerPlayer p, Community.Entry t, Runnable back) {
        panel(p, "工单 " + t.id(), v -> {
            v.button(11, Items.PAPER, t.kind() + " · " + t.state(), null, t.sender(), t.body());
            if (!t.answer().isEmpty()) v.button(13, Items.BOOK, "管理员回复", null, t.answer());
            if (!t.closing().isEmpty()) v.button(15, Items.BOOK, "结单说明", null, t.closing());
            if ("待处理".equals(t.state())) v.button(30, Items.WRITABLE_BOOK, "回复", () -> ticketAction(p, t, "回复", back));
            if ("待处理".equals(t.state()) || "已回复".equals(t.state()))
                v.button(32, material("lime_concrete"), "结单", () -> ticketAction(p, t, "结单", back));
            v.back(back);
        });
    }

    private void ticketAction(ServerPlayer p, Community.Entry ticket, String action, Runnable back) {
        input(p, action + " · " + ticket.id(), action.equals("结单") ? "已解决" : "", text -> {
            if (text.isBlank() && action.equals("回复")) {
                message(p, "回复不能为空", false);
                detail(p, ticket, back);
                return;
            }
            Context ctx = new Context("Game", false, "", p.getUUID().toString(), p.getName().getString(), true);
            var screen = p.containerMenu;
            reportIO.execute(() -> {
                String result = community.command(ctx, action, ticket.id() + " " + text.trim(), (a,n) -> false);
                server.execute(() -> {
                    if (!active(p, screen)) return;
                    message(p, result, result.startsWith("已处理："));
                    back.run();
                });
            });
        });
    }

    private void members(ServerPlayer p, int page) {
        String[] names = whitelist.getWhitelist();
        Arrays.sort(names, String.CASE_INSENSITIVE_ORDER);
        Runnable refresh = () -> members(p, page);
        page(p, "白名单 · " + names.length + " 人", names.length, page, n -> members(p, n), () -> openMain(p), v -> {
            v.button(4, Items.EMERALD, "添加玩家", () -> input(p, "输入 Java 玩家名", "", text -> {
                updateMember(p, text.trim(), true);
                refresh.run();
            }));
            for (int i = 0; i < 28 && page*28+i < names.length; i++) {
                String name = names[page*28+i];
                v.button(cell(i), Items.PLAYER_HEAD, name, () -> panel(p, "移出白名单？", confirm -> {
                    confirm.button(20, material("red_concrete"), "确认移除 " + name, () -> {
                        updateMember(p, name, false);
                        refresh.run();
                    });
                    confirm.button(24, Items.ARROW, "取消", refresh);
                }), "左键进入移除确认页");
            }
        });
    }

    private void updateMember(ServerPlayer p, String name, boolean add) {
        if (!name.matches("[A-Za-z0-9_]{3,16}")) { message(p, "请输入有效 Java 玩家名", false); return; }
        if (whitelist.isWhitelisted(name) == add) {
            message(p, add ? "该玩家已在白名单中" : "该玩家已不在白名单中", false);
            return;
        }
        boolean ok = add ? whitelist.addPlayer(name) : whitelist.removePlayer(name);
        message(p, ok ? (add ? "已添加 " : "已移除 ") + name : "白名单操作失败，请检查玩家名及服务端日志", ok);
    }
}
