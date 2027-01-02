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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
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
    // Menu saves are debounced: rapid edits coalesce into one reload, run off the server thread
    // (reloadAll already runs off-thread when triggered from chat commands).
    private static final ScheduledExecutorService RELOAD_TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "kele-menu-reload");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pendingReload;
    private ServerPlayer reloadNotice;
    // 玩家菜单提交冷却（防刷）：每人 20 秒最多提交一条；另有 Community 的
    // 「5 条待处理上限」和 300 字上限兜底。仅菜单路径，命令路径不受影响。
    private static final long SUBMIT_COOLDOWN_MS = 20_000;
    private final Map<UUID, Long> lastSubmit = new HashMap<>();

    public MenuSystem(YamlConfig config, Runnable reload, Community community,
                      WhitelistManager whitelist, MinecraftServer server, Executor reportIO) {
        this.settings = new MenuConfig(config);
        this.reload = reload;
        this.community = community;
        this.whitelist = whitelist;
        this.server = server;
        this.reportIO = reportIO;
    }

    /** 在线且可操作（普通玩家菜单的门槛）；server thread only. */
    private boolean present(ServerPlayer p) {
        return server.isRunning() && server.getPlayerList().getPlayer(p.getUUID()) == p
                && p.isAlive() && !p.isSpectator();
    }

    /** OP 权限（管理菜单的门槛）；server thread only. */
    private boolean permitted(ServerPlayer p) {
        return present(p)
                && McBridge.get().commandPermission().test(p.createCommandSourceStack());
    }

    /** 管理页校验：屏幕对得上且仍是 OP，否则关掉（防开着菜单被 de-op 后继续操作）。 */
    private boolean active(ServerPlayer p, AbstractContainerMenu screen) {
        if (!server.isRunning() || p.containerMenu != screen || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        if (permitted(p)) return true;
        p.closeContainer();
        return false;
    }

    /** 玩家页校验：屏幕对得上且玩家还在即可，不要求 OP。 */
    private boolean activePlayer(ServerPlayer p, AbstractContainerMenu screen) {
        if (!server.isRunning() || p.containerMenu != screen || server.getPlayerList().getPlayer(p.getUUID()) != p) return false;
        if (present(p)) return true;
        p.closeContainer();
        return false;
    }

    private boolean active(ServerPlayer p, AbstractContainerMenu screen, boolean adminOnly) {
        return adminOnly ? active(p, screen) : activePlayer(p, screen);
    }

    private void actionFailed(ServerPlayer p, AbstractContainerMenu screen) {
        actionFailed(p, screen, true);
    }

    private void actionFailed(ServerPlayer p, AbstractContainerMenu screen, boolean adminOnly) {
        try {
            message(p, "操作失败，请重试或查看服务端日志", false);
            if (p.containerMenu == screen && present(p)) {
                if (adminOnly && permitted(p)) openMain(p);
                else if (!adminOnly) openPlayer(p);
            }
        } catch (RuntimeException ignored) { }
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
        /** true=管理页，每次点击复查 OP；false=玩家页（反馈/工单），只查在线。 */
        private final boolean adminOnly;
        private boolean pending;

        Panel(int id, Inventory inventory, ServerPlayer owner) { this(id, inventory, owner, true); }

        Panel(int id, Inventory inventory, ServerPlayer owner, boolean adminOnly) {
            super(id, inventory);
            this.owner = owner;
            this.adminOnly = adminOnly;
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
                try {
                    if (active(owner, this, adminOnly)) action.run();
                } catch (RuntimeException e) { actionFailed(owner, this, adminOnly); }
                finally { pending = false; }
            });
        }
    }

    private void panel(ServerPlayer p, String title, Consumer<Panel> build) {
        panel(p, title, true, build);
    }

    private void panel(ServerPlayer p, String title, boolean adminOnly, Consumer<Panel> build) {
        p.openMenu(new SimpleMenuProvider((id, inv, owner) -> {
            Panel view = new Panel(id, inv, p, adminOnly);
            build.accept(view);
            return view;
        }, Component.literal(title)));
    }

    static final class Form extends MenuInput.Anvil {
        private final Runnable resetCost;
        private final Consumer<String> callback;
        private final int limit;
        private String text;
        private boolean submitted;

        Form(int id, Inventory inventory, Runnable resetCost, String initial, int limit, Consumer<String> callback) {
            super(id, inventory);
            this.resetCost = resetCost;
            this.limit = limit;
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
            if (submitted || text == null || !MenuConfig.validText(name, limit)) return false;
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
        input(p, title, initial, MenuConfig.LIMIT, callback);
    }

    private void input(ServerPlayer p, String title, String initial, int limit, Consumer<String> callback) {
        input(p, title, initial, limit, true, callback);
    }

    private void input(ServerPlayer p, String title, String initial, int limit, boolean adminOnly,
                       Consumer<String> callback) {
        p.openMenu(new SimpleMenuProvider((id, inv, owner) -> new Form(id, inv,
                () -> p.connection.send(new ClientboundContainerSetDataPacket(id, 0, 0)), initial, limit, text -> {
                    var screen = p.containerMenu;
                    MenuInput.later(server, () -> {
                        try {
                            if (active(p, screen, adminOnly)) callback.accept(text);
                        } catch (RuntimeException e) { actionFailed(p, screen, adminOnly); }
                    });
                }), Component.literal(shorten(title, 20))));
    }

    static int cell(int index) { return 10 + index / 7 * 9 + index % 7; }

    private void page(ServerPlayer p, String title, int count, int requested, IntConsumer jump,
                      Runnable back, Consumer<Panel> fill) {
        page(p, title, count, requested, jump, back, true, fill);
    }

    private void page(ServerPlayer p, String title, int count, int requested, IntConsumer jump,
                      Runnable back, boolean adminOnly, Consumer<Panel> fill) {
        int pages = Math.max(1, (count + 27) / 28);
        int current = Math.max(0, Math.min(requested, pages - 1));
        if (current != requested) { jump.accept(current); return; }
        panel(p, shorten(title, 18) + "  " + (current + 1) + "/" + pages, adminOnly, view -> {
            if (count == 0) view.button(22, Items.PAPER, "暂无条目", null);
            if (current > 0) view.button(47, Items.ARROW, "上一页", () -> jump.accept(current - 1));
            if (current + 1 < pages) view.button(51, Items.ARROW, "下一页", () -> jump.accept(current + 1));
            view.back(back);
            fill.accept(view);
        });
    }

    /** /kelemenu 入口（/kele menu 别名同此）：OP 进管理菜单，普通玩家进反馈/工单菜单。 */
    public void openMain(ServerPlayer p) {
        if (!present(p)) return;
        if (!permitted(p)) { openPlayer(p); return; }
        panel(p, "可乐的 ServerLink · 管理", v -> {
            v.button(20, Items.COMPARATOR, "配置文件", () -> config(p, "", 0, () -> openMain(p)),
                    "浏览和修改服务器设置", "混凝土切换选项，铁砧输入新值");
            v.button(22, Items.WRITABLE_BOOK, "反馈与举报", () -> tickets(p), "查看、回复和结单");
            v.button(24, Items.PLAYER_HEAD, "白名单", () -> members(p, 0), "查看、添加和移除玩家");
            v.button(49, Items.BARRIER, "关闭", p::closeContainer);
        });
    }

    private void config(ServerPlayer p, String prefix, int page, Runnable back) {
        var nodes = settings.children(prefix);
        String title = prefix.isEmpty() ? "服务器设置" : settings.node(prefix).label();
        Runnable refresh = () -> config(p, prefix, page, back);
        page(p, title, nodes.size(), page, n -> config(p, prefix, n, back), back, v -> {
            for (int i = 0; i < 28 && page*28+i < nodes.size(); i++) {
                MenuConfig.Node node = nodes.get(page*28+i);
                String key = node.label(), path = node.path();
                int slot = cell(i);
                switch (node.kind()) {
                    case FOLDER -> v.button(slot, Items.CHEST, key + "  ›", () -> config(p, path, 0, refresh), node.help(), "左键进入子菜单");
                    case LOCKED -> v.button(slot, Items.BARRIER, key, null, node.help(), "这一项请在配置文件里改");
                    case SWITCH, CHOICE -> {
                        String value = node.kind() == MenuConfig.Kind.SWITCH ? String.valueOf(!((Boolean) node.next())) : node.value().toString();
                        v.button(slot, material(node.color()), key + " · " + value,
                                () -> save(p, node, "", -1, refresh), node.help(), "左键切换为 " + node.next() + " 并保存");
                    }
                    case INPUT -> {
                        String value = node.value().toString();
                        v.button(slot, node.value() instanceof Number ? Items.PAPER : Items.NAME_TAG, key,
                                () -> input(p, key, value, s -> save(p, node, s, -1, refresh)),
                                node.help(), "当前值  " + (value.isEmpty() ? "（空）" : value), "左键打开铁砧，点击右侧绿宝石保存");
                    }
                    case LIST -> v.button(slot, Items.WRITABLE_BOOK, key + " · " + ((List<?>) node.value()).size() + " 项",
                            () -> entries(p, path, 0, refresh), node.help(), "左键逐条编辑");
                }
            }
        });
    }

    private void entries(ServerPlayer p, String path, int page, Runnable back) {
        var node = settings.node(path);
        if (node.kind() != MenuConfig.Kind.LIST) { back.run(); return; }
        var list = (List<?>) node.value();
        Runnable refresh = () -> entries(p, path, page, back);
        page(p, node.label(), list.size(), page, n -> entries(p, path, n, back), back, v -> {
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
                scheduleReload(p);
                message(p, "已保存「" + node.label() + "」，稍后自动生效（连续修改会合并）", true);
            }
        } catch (IllegalArgumentException e) { message(p, e.getMessage(), false); }
        catch (IOException e) { message(p, "无法保存，请检查配置格式和写入权限", false); }
        refresh.run();
    }

    /** Coalesce bursts of menu edits into a single reload 3s after the last save, off-thread. */
    private synchronized void scheduleReload(ServerPlayer p) {
        reloadNotice = p;
        if (pendingReload != null) pendingReload.cancel(false);
        pendingReload = RELOAD_TIMER.schedule(() -> {
            ServerPlayer notice;
            synchronized (MenuSystem.this) { notice = reloadNotice; pendingReload = null; }
            if (!server.isRunning()) return; // saved to file; next start reads it
            String error = null;
            try { reload.run(); }
            catch (RuntimeException e) { error = "已保存，但重载失败，请检查日志"; }
            String result = error;
            server.execute(() -> {
                if (notice != null && server.getPlayerList().getPlayer(notice.getUUID()) == notice)
                    message(notice, result == null ? "配置已重载生效" : result, result == null);
            });
        }, 3, TimeUnit.SECONDS);
    }

    /** 普通玩家菜单：只有新建工单/反馈和查看自己的记录，进不了配置/白名单/管理页。 */
    public void openPlayer(ServerPlayer p) {
        if (!present(p)) return;
        panel(p, "反馈与工单", false, v -> {
            v.button(20, Items.WRITABLE_BOOK, "新建工单", () -> createTicket(p, "工单"),
                    "遇到问题找管理员帮忙", "左键填写内容");
            v.button(22, Items.BOOK, "新建反馈", () -> createTicket(p, "反馈"),
                    "提建议或反馈体验", "左键填写内容");
            v.button(24, Items.PAPER, "我的工单与反馈", () -> myTickets(p, 0),
                    "查看自己提交的记录和回复");
            v.button(49, Items.BARRIER, "关闭", p::closeContainer);
        });
    }

    private void createTicket(ServerPlayer p, String kind) {
        createSegment(p, kind, new StringBuilder());
    }

    // 与管理员回复一样分段输入（铁砧每段约 50 字，拼到 Community 的 300 字上限）。
    private void createSegment(ServerPlayer p, String kind, StringBuilder draft) {
        input(p, "新建" + kind, "", 300, false, text -> {
            String part = text.trim();
            if (draft.length() + part.length() > 300) {
                message(p, "内容超过 300 字上限，本段未加入", false);
            } else {
                draft.append(part);
            }
            panel(p, kind + " · 已输入 " + draft.length() + "/300 字", false, v -> {
                v.button(13, Items.PAPER, "当前内容", null,
                        draft.length() == 0 ? "（空）" : draft.toString());
                v.button(29, material("lime_concrete"), "完成并提交", () -> {
                    if (draft.length() == 0) {
                        message(p, "内容不能为空", false);
                        openPlayer(p);
                        return;
                    }
                    submitPlayerTicket(p, kind, draft.toString());
                });
                if (draft.length() < 300)
                    v.button(31, Items.WRITABLE_BOOK, "继续输入下一段",
                            () -> createSegment(p, kind, draft),
                            "铁砧每段最多约 50 字", "可分多段拼到 300 字");
                v.button(33, Items.BARRIER, "取消", () -> openPlayer(p));
            });
        });
    }

    private void submitPlayerTicket(ServerPlayer p, String kind, String text) {
        long now = System.currentTimeMillis();
        Long last = lastSubmit.get(p.getUUID());
        if (last != null && now - last < SUBMIT_COOLDOWN_MS) {
            message(p, "提交太频繁了，请等 " + ((SUBMIT_COOLDOWN_MS - (now - last) + 999) / 1000) + " 秒再试", false);
            openPlayer(p);
            return;
        }
        lastSubmit.put(p.getUUID(), now);
        String uuid = p.getUUID().toString();
        Context ctx = new Context("Game", true, uuid, uuid, p.getName().getString(), false);
        var screen = p.containerMenu;
        reportIO.execute(() -> {
            String result;
            try {
                result = community.command(ctx, kind.equals("工单") ? "新建工单" : "反馈", text, (a, n) -> false);
            } catch (RuntimeException e) { result = null; }
            String outcome = result;
            server.execute(() -> {
                if (outcome == null || !outcome.startsWith("已登记")) lastSubmit.remove(p.getUUID(), now);
                if (!activePlayer(p, screen)) {
                    if (present(p) && outcome != null) message(p, outcome, outcome.startsWith("已登记"));
                    return;
                }
                if (outcome == null) message(p, "提交失败，请查看服务端日志", false);
                else message(p, outcome, outcome.startsWith("已登记"));
                openPlayer(p);
            });
        });
    }

    private void myTickets(ServerPlayer p, int page) {
        var screen = p.containerMenu;
        String owner = "Game:" + p.getUUID();
        reportIO.execute(() -> {
            List<Community.Entry> rows;
            try { rows = community.mine(owner); }
            catch (IOException | RuntimeException e) {
                server.execute(() -> {
                    if (activePlayer(p, screen)) { message(p, "记录读取失败", false); openPlayer(p); }
                });
                return;
            }
            server.execute(() -> {
                if (!activePlayer(p, screen)) return;
                Runnable refresh = () -> myTickets(p, page);
                page(p, "我的工单与反馈", rows.size(), page, n -> myTickets(p, n),
                        () -> openPlayer(p), false, v -> {
                    for (int i = 0; i < 28 && page*28+i < rows.size(); i++) {
                        var t = rows.get(page*28+i);
                        v.button(cell(i), Items.BOOK, t.kind() + " · " + t.state(),
                                () -> playerDetail(p, t, refresh), t.id(),
                                shorten(t.body(), 78), "左键查看详情");
                    }
                });
            });
        });
    }

    /** 玩家看自己的记录：只读，没有回复/结单按钮。 */
    private void playerDetail(ServerPlayer p, Community.Entry t, Runnable back) {
        panel(p, "记录 " + t.id(), false, v -> {
            v.button(11, Items.PAPER, t.kind() + " · " + t.state(), null, t.body());
            if (!t.answer().isEmpty()) v.button(13, Items.BOOK, "管理员回复", null, t.answer());
            if (!t.closing().isEmpty()) v.button(15, Items.BOOK, "结单说明", null, t.closing());
            v.back(back);
        });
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

    // Community allows 300 chars; the vanilla anvil field caps at 50, so long replies are
    // entered in segments (clients that allow longer input can still do it in one go).
    private void ticketAction(ServerPlayer p, Community.Entry ticket, String action, Runnable back) {
        ticketSegment(p, ticket, action, back, new StringBuilder());
    }

    private void ticketSegment(ServerPlayer p, Community.Entry ticket, String action, Runnable back,
                               StringBuilder draft) {
        String initial = draft.length() == 0 && action.equals("结单") ? "已解决" : "";
        input(p, action + " · " + ticket.id(), initial, 300, text -> {
            String part = text.trim();
            if (draft.length() + part.length() > 300) {
                message(p, "内容超过 300 字上限，本段未加入", false);
            } else {
                draft.append(part);
            }
            panel(p, action + " · 已输入 " + draft.length() + "/300 字", v -> {
                v.button(13, Items.PAPER, "当前内容", null,
                        draft.length() == 0 ? "（空）" : draft.toString());
                v.button(29, material("lime_concrete"), "完成并提交", () -> {
                    if (draft.length() == 0 && action.equals("回复")) {
                        message(p, "回复不能为空", false);
                        detail(p, ticket, back);
                        return;
                    }
                    submitTicket(p, ticket, action, back, draft.toString());
                });
                if (draft.length() < 300)
                    v.button(31, Items.WRITABLE_BOOK, "继续输入下一段",
                            () -> ticketSegment(p, ticket, action, back, draft),
                            "铁砧每段最多约 50 字", "可分多段拼到 300 字");
                v.button(33, Items.BARRIER, "取消", () -> detail(p, ticket, back));
            });
        });
    }

    private void submitTicket(ServerPlayer p, Community.Entry ticket, String action, Runnable back, String text) {
        Context ctx = new Context("Game", false, "", p.getUUID().toString(), p.getName().getString(), true);
        var screen = p.containerMenu;
        reportIO.execute(() -> {
            // The queue may be long; re-verify permission on the server thread right before
            // executing, so a de-opped/offline player cannot still reply or close.
            server.execute(() -> {
                if (!permitted(p)) {
                    if (server.getPlayerList().getPlayer(p.getUUID()) == p)
                        message(p, "权限已变化，工单未处理", false);
                    return;
                }
                try {
                    reportIO.execute(() -> {
                        String result;
                        try { result = community.command(ctx, action, ticket.id() + " " + text, (a, n) -> false); }
                        catch (RuntimeException e) { result = null; }
                        String outcome = result;
                        server.execute(() -> {
                            if (!active(p, screen)) return;
                            if (outcome == null) { message(p, "工单处理失败，请查看服务端日志", false); }
                            else message(p, outcome, outcome.startsWith("已处理："));
                            back.run();
                        });
                    });
                } catch (RuntimeException e) { actionFailed(p, screen); }
            });
        });
    }

    private void members(ServerPlayer p, int page) {
        String[] names = Arrays.stream(whitelist.getWhitelist())
                .filter(n -> n != null && !n.isBlank()).toArray(String[]::new);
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
        if (add) {
            if (!name.matches("[A-Za-z0-9_]{3,16}")) { message(p, "请输入有效 Java 玩家名", false); return; }
        } else if (name.isBlank() || name.length() > 64
                || name.chars().anyMatch(c -> c == '§' || Character.isISOControl(c))) {
            // Existing entries may be Bedrock/Geyser names (.Steve, names with spaces);
            // removal must not apply the Java-name regex, only command-safety checks.
            message(p, "该白名单条目名称异常，请在控制台移除", false);
            return;
        }
        if (whitelist.isWhitelisted(name) == add) {
            message(p, add ? "该玩家已在白名单中" : "该玩家已不在白名单中", false);
            return;
        }
        boolean ok = add ? whitelist.addPlayer(name) : whitelist.removePlayer(name);
        // Never report success on the command alone; confirm the real whitelist state.
        ok = ok && whitelist.isWhitelisted(name) == add;
        message(p, ok ? (add ? "已添加 " : "已移除 ") + name
                : "白名单操作未生效，请检查玩家名（在线模式需玩家先联过一次）及服务端日志", ok);
    }
}
