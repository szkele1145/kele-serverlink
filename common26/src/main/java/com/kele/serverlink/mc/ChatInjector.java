package com.kele.serverlink.mc;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.util.ColorCodes;
import com.kele.serverlink.util.Lang;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * MC 聊天注入器。
 *
 * <p>把 QQ→MC 的消息以 <b>系统消息包</b>（{@link ClientboundSystemChatPacket}）
 * 广播到游戏内。
 *
 * <p>为什么用系统消息包而不是普通聊天
 * <p>--------------------------------
 * <ul>
 *   <li>系统消息通道**不做聊天签名验证** —— 未签名 / offline 服务器上
 *       不会再出现「聊天验证错误」；</li>
 *   <li>渲染的是纯文本本身（所见即所得），不经过聊天头 / 玩家档案解析，
 *       因此不依赖 UUID、头像；</li>
 *   <li>无需任何客户端 mod，原版服务器即可用。</li>
 * </ul>
 *
 * <p>与「用 {@code /tellraw} 命令下发」的对比
 * <p>------------------------------------------
 * 旧实现用 {@code server.execute("tellraw @a <json>")}，那条路要走 brigadier
 * 的命令解析：引号、反斜杠、换行都得转义，转义错了整条消息丢失。本实现
 * <b>直接构造数据包</b>，没有任何转义环节，也没有命令长度上限。
 */
public final class ChatInjector {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Inject");

    /** 注入统计（/kele 状态用）。 */
    public static final class Stats {
        public volatile long totalMessages = 0;
        public volatile long totalDelivered = 0;
        public volatile String lastMessage = "";
        public volatile long lastAtMs = 0;
    }

    private static final Stats STATS = new Stats();

    private static volatile MinecraftServer server;

    private ChatInjector() {
    }

    public static void setServer(MinecraftServer s) {
        server = s;
    }

    public static MinecraftServer getServer() {
        return server;
    }

    public static Stats getStats() {
        return STATS;
    }

    /**
     * 注入一条聊天消息，返回送达玩家数。
     *
     * @param rawLine 完整的消息行（调用方已拼好 {@code [QQ转发]名字:内容}）
     * @return 送达的玩家数（无在线玩家时为 0）
     */
    public static int inject(String rawLine) {
        return inject(Component.literal(rawLine));
    }

    /**
     * 注入一条聊天组件，返回送达玩家数。
     *
     * <p><b>线程语义</b>：QQ 事件从 WS 接收线程进来，而遍历玩家列表 /
     * 持有连接对象**必须在服务器主线程** —— 主线程同时在做玩家登录/断开，
     * 跨线程遍历会撞上 ConcurrentModificationException 或给半断开的连接
     * 发包。所以这里把整个发送投递到主线程（{@code execute}，非阻塞），
     * WS 线程立即返回 0（已投递数在主线程回调里统计）。
     *
     * @param content 消息组件
     * @return 本次同步送达数（跨线程投递时为 0，实际送达由主线程完成）
     */
    public static int inject(Component content) {
        MinecraftServer srv = server;
        if (srv == null) {
            return 0;
        }

        String plain = content.getString();
        String logMsg = plain.length() > 100 ? plain.substring(0, 100) + "…" : plain;
        STATS.totalMessages += 1;
        STATS.lastMessage = logMsg;
        STATS.lastAtMs = System.currentTimeMillis();

        Runnable deliver = () -> {
            List<ServerPlayer> players = srv.getPlayerList().getPlayers();
            int delivered = 0;
            if (!players.isEmpty()) {
                ClientboundSystemChatPacket packet =
                        new ClientboundSystemChatPacket(content, false);
                for (ServerPlayer p : players) {
                    try {
                        p.connection.send(packet);
                        delivered++;
                    } catch (Exception e) {
                        LOGGER.warn("[Kele] 注入到 {} 失败: {}",
                                p.getGameProfile().name(), e.toString());
                    }
                }
            }
            STATS.totalDelivered += delivered;
            LOGGER.info("[Kele] {}（送达 {} 人）", logMsg, delivered);
        };

        if (srv.isSameThread()) {
            // 已在主线程（如 /kele 命令路径）→ 直接发，返回真实送达数
            deliver.run();
            return 1;
        }
        // WS 接收线程 → 投递到主线程（非阻塞），不等待 tick
        srv.execute(deliver);
        return 0;
    }

    /**
     * 构造 QQ→MC 的消息行（纯文本）。
     *
     * <p>格式：{@code [群名] [QQ转发]名字:消息内容}
     * <ul>
     *   <li>{@code showGroupPrefix} 只控制开头的 {@code [群名]}；</li>
     *   <li>{@code [QQ转发]名字:} 永远存在（不受任何开关影响）；</li>
     *   <li>名字与正文都做颜色码脱敏 —— 昵称是用户可控的。</li>
     * </ul>
     *
     * @param prefixColor 头部着色（{@code red} / {@code gold} / {@code #RRGGBB}），
     *                    传空表示不着色
     */
    public static String buildLine(String groupName, boolean showGroupPrefix,
                                   String displayName, String plainText,
                                   String prefixColor) {
        StringBuilder sb = new StringBuilder();
        if (showGroupPrefix && groupName != null && !groupName.isEmpty()) {
            sb.append('[').append(ColorCodes.strip(groupName)).append("] ");
        }
        String name = ColorCodes.sanitizeName(displayName);
        if (name.isEmpty()) {
            name = Lang.t("k.301d6048a5");
        }
        sb.append(Lang.t("k.qq_forward_prefix")).append(name).append(":");
        sb.append(plainText == null ? "" : plainText);
        return sb.toString();
    }

    /**
     * 构造带头部着色的消息组件。
     *
     * <p><b>不用 {@code §} 文本码着色</b>，而是走 Minecraft 的
     * {@link net.minecraft.network.chat.Style} —— 这样颜色只作用于我们
     * 明确指定的那一段，用户可控文本里的 {@code §} 依然被剥掉，不会
     * 借颜色码伪造格式。
     */
    public static Component buildComponent(String groupName, boolean showGroupPrefix,
                                           String displayName, String plainText,
                                           String prefixColor) {
        // 1.21.1 的 Component 是不可变树；拼接兄弟节点要用 MutableComponent
        // 的 append(...)（Component 接口上没有这个方法）。
        MutableComponent result = Component.empty();
        if (showGroupPrefix && groupName != null && !groupName.isEmpty()) {
            result.append(Component.literal("[" + ColorCodes.strip(groupName) + "] ")
                    .withStyle(ChatFormatting.GOLD));
        }
        String name = ColorCodes.sanitizeName(displayName);
        if (name.isEmpty()) {
            name = Lang.t("k.301d6048a5");
        }
        MutableComponent head = Component.literal(Lang.t("k.qq_forward_prefix") + name + ":");
        Integer color = parseColor(prefixColor);
        if (color != null) {
            head.withStyle(style -> style.withColor(color));
        }
        result.append(head);
        result.append(renderPlain(plainText));
        return result;
    }

    /** 图片占位标记：{@code \u27E6IMG\u27E7<url>\u27E6/IMG\u27E7}。 */
    private static final java.util.regex.Pattern IMG_MARK =
            java.util.regex.Pattern.compile("\\u27E6IMG\\u27E7(.*?)\\u27E6/IMG\\u27E7",
                    java.util.regex.Pattern.DOTALL);

    /**
     * 把正文渲染成 Component：普通文字原样，图片标记变成**可点击**的
     * {@code [图片]}（ClickEvent.OPEN_URL）—— 点一下打开浏览器看图。
     */
    private static net.minecraft.network.chat.MutableComponent renderPlain(String plainText) {
        net.minecraft.network.chat.MutableComponent out = Component.empty();
        if (plainText == null || plainText.isEmpty()) {
            return out;
        }
        java.util.regex.Matcher m = IMG_MARK.matcher(plainText);
        int last = 0;
        boolean found = false;
        while (m.find()) {
            found = true;
            if (m.start() > last) {
                out.append(Component.literal(plainText.substring(last, m.start())));
            }
            String url = m.group(1) == null ? "" : m.group(1).trim();
            if (url.isEmpty()) {
                out.append(Component.literal(Lang.t("k.e905acfd12")));
            } else {
                out.append(Component.literal(Lang.t("k.e905acfd12")).withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        // 26.x：ClickEvent/HoverEvent 改为 record 实现类，构造器带 URI/Component
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(url)))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                                Component.literal(Lang.t("k.30b2e1e7a4") + url)))));
            }
            last = m.end();
        }
        if (!found) {
            return out.append(Component.literal(plainText));
        }
        if (last < plainText.length()) {
            out.append(Component.literal(plainText.substring(last)));
        }
        return out;
    }

    /**
     * 解析颜色配置：颜色名（{@code red}）或 {@code #RRGGBB}。
     *
     * @return RGB 值；无法解析返回 {@code null}（不着色）
     */
    private static Integer parseColor(String color) {
        if (color == null) {
            return null;
        }
        String c = color.trim();
        if (c.isEmpty()) {
            return null;
        }
        if (c.startsWith("#")) {
            try {
                return (int) Long.parseLong(c.substring(1), 16) & 0xFFFFFF;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        // 26.x：ChatFormatting 去掉了 getByName/getColor，改用枚举名 + TextColor.fromLegacyFormat
        ChatFormatting named;
        try {
            named = ChatFormatting.valueOf(c.toUpperCase().replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (named == ChatFormatting.RESET) {
            return null;
        }
        return net.minecraft.network.chat.TextColor.fromLegacyFormat(named).getValue();
    }
}
