package com.kele.serverlink.mc;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.util.Lang;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 远程命令执行（**不需要 RCON 端口**）。
 *
 * <p>旧 MCDR 插件用 {@code rcon_query(cmd)} —— 那需要服务器开启 RCON
 * 端口（对外暴露的管理端口，单端口面板服开不了，也有安全风险）。
 *
 * <p>在 mod 里直接调服务端的命令系统，并**借用 {@code RconConsoleSource}
 * 的输出缓冲**捕获文本：
 * <ul>
 *   <li>{@code server.rconConsoleSource.prepareForCommand()} 清空缓冲；</li>
 *   <li>用它 {@code createCommandSourceStack()} 产生的执行源会把所有
 *       成功/失败消息写进缓冲；</li>
 *   <li>{@code getCommandResponse()} 取回文本。</li>
 * </ul>
 *
 * <p><b>不启动 RCON 线程</b>（{@code rconThread}）—— 我们只用这个类当
 * "输出水槽"，网络端口完全不涉及。这是"单端口面板服也能远程执行命令"
 * 的实现基础。
 */
public final class CommandExecutor {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Exec");

    /**
     * #执行 / 启动指令的命令**白名单**（旧黑名单可被 minecraft:stop、
     * execute run stop 等绕过，且 op/give/kill @a 全部放行）。
     *
     * <p>规则：
     * <ul>
     *   <li>首词归一化：剥前导 {@code /}、命名空间前缀
     *       （{@code minecraft:stop} → {@code stop}，任意 {@code xxx:} 同理）；</li>
     *   <li>不在白名单一律拒绝（op/deop/ban/kick/kill/stop/function/
     *       datapack/summon/fill/data modify 等危险命令天然被挡）；</li>
     *   <li>{@code execute} 只允许带 {@code run} 且子命令递归过白名单
     *       （{@code execute ... run minecraft:stop} 同样被挡）；</li>
     *   <li>子命令级限制：{@code whitelist off}、{@code worldborder} 非 get、
     *       {@code save-off} 等拒绝；</li>
     *   <li>定向命令（give/clear/effect/enchant/tp/advancement/item/xp 等）
     *       拒绝 {@code @a}/{@code @e} 全体选择器，防一键影响全服玩家。</li>
     * </ul>
     * 管理员确需白名单外命令请到服务器控制台执行。
     */
    private static final java.util.Set<String> ALLOWED_COMMANDS = java.util.Set.of(
            "help", "list", "say", "tell", "msg", "w", "me", "teammsg", "tm",
            "tellraw", "title", "seed", "time", "weather", "gamerule",
            "difficulty", "gamemode", "defaultgamemode", "tp", "teleport",
            "spawnpoint", "setworldspawn", "worldborder", "whitelist",
            "save-all", "save-on", "xp", "experience", "effect", "enchant",
            "give", "clear", "item", "scoreboard", "team", "bossbar",
            "advancement", "attribute", "loot", "particle", "playsound",
            "stopsound", "locate", "tag", "trigger", "spectate", "rotate",
            "execute", "tps", "mspt", "spark", "kele", "klsl");

    /** 拒绝全体选择器的定向命令。 */
    private static final java.util.Set<String> NO_MASS_SELECTOR = java.util.Set.of(
            "give", "clear", "effect", "enchant", "tp", "teleport", "gamemode",
            "advancement", "item", "xp", "experience", "spawnpoint", "attribute",
            "loot", "damage");

    /** 归一化首词：剥 / 与命名空间前缀、转小写。 */
    private static String normalizeHead(String token) {
        String head = token.trim().toLowerCase(java.util.Locale.ROOT);
        while (head.startsWith("/")) {
            head = head.substring(1);
        }
        int colon = head.indexOf(':');
        if (colon >= 0) {
            head = head.substring(colon + 1);
        }
        return head;
    }

    /**
     * 命令是否被拦截。
     *
     * @return 拦截原因（归一化首词）；放行返回 {@code null}
     */
    private static String blockedReason(String command) {
        if (command == null) {
            return "";
        }
        // 换行/控制字符：一条聊天消息只许一条命令，防拼接注入
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c == '\n' || c == '\r' || (c < 0x20 && c != '\t')) {
                return "control-char";
            }
        }
        String trimmed = command.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            return "";
        }
        String[] tokens = trimmed.split("\\s+");
        String head = normalizeHead(tokens[0]);
        if (!ALLOWED_COMMANDS.contains(head)) {
            return head;
        }
        // execute：必须有 run 且子命令递归过白名单（嵌套 execute 同理）
        if (head.equals("execute")) {
            for (int i = 1; i < tokens.length; i++) {
                if (tokens[i].equalsIgnoreCase("run") && i + 1 < tokens.length) {
                    String sub = String.join(" ",
                            java.util.Arrays.copyOfRange(tokens, i + 1, tokens.length));
                    String subBlocked = blockedReason(sub);
                    if (subBlocked != null) {
                        return subBlocked;
                    }
                    // execute as @a run give @s ... 同样是全体定向操作
                    if (NO_MASS_SELECTOR.contains(normalizeHead(tokens[i + 1]))) {
                        for (int j = 1; j < i; j++) {
                            String t = tokens[j].toLowerCase(java.util.Locale.ROOT);
                            if (t.equals("@a") || t.startsWith("@a[")
                                    || t.equals("@e") || t.startsWith("@e[")) {
                                return "execute @a/@e";
                            }
                        }
                    }
                    return null;
                }
            }
            return head; // 无 run 的 execute（store 等）不放行
        }
        // 子命令级危险拦截
        if (head.equals("whitelist") && tokens.length > 1
                && tokens[1].equalsIgnoreCase("off")) {
            return "whitelist off";
        }
        if (head.equals("worldborder") && tokens.length > 1
                && !tokens[1].equalsIgnoreCase("get")) {
            return "worldborder " + tokens[1].toLowerCase(java.util.Locale.ROOT);
        }
        // 定向命令拒绝 @a/@e 全体选择器（含 @a[...] 形态）
        if (NO_MASS_SELECTOR.contains(head)) {
            for (int i = 1; i < tokens.length; i++) {
                String t = tokens[i].toLowerCase(java.util.Locale.ROOT);
                if (t.equals("@a") || t.startsWith("@a[")
                        || t.equals("@e") || t.startsWith("@e[")) {
                    return head + " @a/@e";
                }
            }
        }
        return null;
    }

    private final MinecraftServer server;

    public CommandExecutor(MinecraftServer server) {
        this.server = server;
    }

    /**
     * 执行一条命令（以控制台身份），输出进服务器日志。
     *
     * @param command 命令（不含前导 /）
     * @return 是否执行成功
     */
    public boolean execute(String command) {
        if (server == null || command == null || command.trim().isEmpty()) {
            return false;
        }
        if (blockedReason(command) != null) {
            LOGGER.warn(Lang.t("k.606a80058a"), command);
            return false;
        }
        // 与 executeAndCapture 同样的线程约束：brigadier 执行必须在主线程
        java.util.concurrent.atomic.AtomicBoolean ok =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable task = () -> {
            try {
                server.getCommands().performPrefixedCommand(
                        server.createCommandSourceStack(), command.trim());
                ok.set(true);
            } catch (Exception e) {
                LOGGER.warn(Lang.t("k.57b8f022cd"), command, e.toString());
            }
        };
        if (server.isSameThread()) {
            task.run();
        } else {
            server.executeBlocking(task);
        }
        return ok.get();
    }

    /**
     * 执行一条命令并捕获其输出。
     *
     * <p>借用 {@code RconConsoleSource} 的 StringBuffer 捕获文本 ——
     * 服务端命令的成功/失败消息都会进缓冲。管理员在 QQ 里执行
     * {@code #执行 say hello} 能直接看到结果，无需 RCON 端口。
     *
     * @param command 命令（不含前导 /）
     * @param limit   最多收集多少字符
     * @return 捕获到的输出；无输出返回空串
     */
    public String executeAndCapture(String command, int limit) {
        if (server == null || command == null || command.trim().isEmpty()) {
            return "";
        }
        String blocked = blockedReason(command);
        if (blocked != null) {
            return Lang.t("k.88e2f12b26") + blocked + Lang.t("k.02f56332f8")
                    + Lang.t("k.c1412834eb");
        }

        // brigadier 命令执行**必须在服务器主线程**：命令可能直接改世界
        // 状态（tp/give/summon...），而 QQ 命令从 WS 接收线程进来 ——
        // 跨线程执行会和 tick 循环并发改世界 → 随机崩溃/存档损坏。
        // 这里用 executeBlocking 把命令钉到主线程跑完再取输出：
        // WS 线程等一个命令的耗时是可接受的（命令都在毫秒级），换来的
        // 是「QQ 里拿到的一定是执行完的真实输出」。
        java.util.concurrent.atomic.AtomicReference<String> result =
                new java.util.concurrent.atomic.AtomicReference<>("");
        Runnable task = () -> {
            try {
                // 自建一个 RconConsoleSource 当"输出水槽"：
                // DedicatedServer 里那个是 private 的，但本类有公开构造器；
                // 它只是个带 StringBuffer 的 CommandSource，不涉及任何网络。
                net.minecraft.server.rcon.RconConsoleSource rconSource =
                        new net.minecraft.server.rcon.RconConsoleSource(server);
                rconSource.prepareForCommand();
                server.getCommands().performPrefixedCommand(
                        rconSource.createCommandSourceStack(), command.trim());
                String text = rconSource.getCommandResponse();
                if (text != null && text.length() > limit) {
                    text = text.substring(0, limit) + "…";
                }
                result.set(text == null ? "" : text.trim());
            } catch (Exception e) {
                LOGGER.warn(Lang.t("k.57b8f022cd"), command, e.toString());
                result.set(Lang.t("k.0773fd2701") + e.getMessage());
            }
        };

        if (server.isSameThread()) {
            task.run();
        } else {
            server.executeBlocking(task);
        }
        return result.get();
    }
}
