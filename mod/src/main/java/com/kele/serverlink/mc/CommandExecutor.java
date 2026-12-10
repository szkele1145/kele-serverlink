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
     * 危险命令黑名单（QQ 侧 #执行 拒绝这些）。
     *
     * <p>为什么拦 {@code stop}：服务器一旦被 QQ 侧停掉，**没有任何途径
     * 远程再启动它**（面板服尤其如此）—— 管理员手滑的代价是服务器直接
     * 下线。要关服请到面板/控制台操作。
     *
     * <p>为什么拦 {@code ban} / {@code ban-ip} / {@code whitelist off}：
     * 这几个是「不可逆且影响他人」的操作；QQ 侧没有二次确认机制，
     * 误触（发错群、发错词）的代价是真玩家被踢。
     */
    private static final String[] BLOCKED_COMMANDS = {
            "stop", "ban", "ban-ip", "banlist", "whitelist off",
    };

    private final MinecraftServer server;

    public CommandExecutor(MinecraftServer server) {
        this.server = server;
    }

    /** 命令首词是否命中黑名单。 */
    private static String blockedReason(String command) {
        // **必须剥离前导 "/" 并归一化空白**：MC 的 performPrefixedCommand 会自动
        // 去掉前导 /，若不在这里同步处理，#执行 /stop 就会绕过黑名单真的停服。
        String head = command.trim().toLowerCase();
        while (head.startsWith("/")) {
            head = head.substring(1).trim();
        }
        head = head.replaceAll("\\s+", " ");
        for (String blocked : BLOCKED_COMMANDS) {
            if (head.equals(blocked) || head.startsWith(blocked + " ")) {
                return blocked;
            }
        }
        return null;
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
