package com.kele.serverlink.whitelist;

import com.kele.serverlink.util.KeleFileLog;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 白名单管理（基于**原版命令**，不依赖额外插件）。
 *
 * <p>为什么不用 whitelist_api 插件
 * <p>---------------------------
 * 旧 MCDR 插件依赖 whitelist_api 插件提供加白/移白能力，没装就整条功能
 * 失效。本 mod 直接调用服务端自己的 {@code /whitelist} 命令：
 * <ul>
 *   <li>原版服务器自带，**不需要任何额外插件**；</li>
 *   <li>离线模式（offline-mode）下 {@code /whitelist add} 同样可用
 *       （用游戏 ID 而非 UUID）；</li>
 *   <li>行为与管理员手动执行完全一致 —— 不会出现「插件加白成功但
 *       服务端实际没放行」的偏差。</li>
 * </ul>
 *
 * <p>注意：原版 {@code /whitelist add} 在开启 online-mode 的服务器上需要
 * 玩家先联过一次（要拿 UUID）。这时会返回失败提示，本类把该提示透传给
 * 上层，用户能看到原因。
 */
public final class WhitelistManager {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Whitelist");

    private final MinecraftServer server;

    public WhitelistManager(MinecraftServer server) {
        this.server = server;
    }

    /**
     * 加入白名单。
     *
     * @param playerName 游戏 ID
     * @return 是否成功
     */
    public boolean addPlayer(String playerName) {
        String name = validName(playerName);
        return name != null && setMembership(name, true);
    }

    /**
     * 命令安全校验（名字会拼进 {@code whitelist add/remove <name>}）。
     * 不套 Java 玩家名正则：基岩/Geyser 名（.Steve、带空格）也要能加/删；
     * 只挡空名、超长、控制字符、§ 和以 / 开头（防拼出另一条命令）。
     *
     * @return trim 后的名字，无效返回 null
     */
    private static String validName(String playerName) {
        if (playerName == null) {
            return null;
        }
        String name = playerName.trim();
        if (name.isEmpty() || name.length() > 64 || name.startsWith("/")
                || name.chars().anyMatch(c -> c == '§' || Character.isISOControl(c))) {
            LOGGER.warn("[白名单] 拒绝无效玩家名: {}", playerName);
            return null;
        }
        return name;
    }

    /**
     * 移出白名单。
     *
     * @param playerName 游戏 ID
     * @return 是否成功
     */
    public boolean removePlayer(String playerName) {
        String name = validName(playerName);
        return name != null && setMembership(name, false);
    }

    /**
     * 是否已在白名单里。
     *
     * @param playerName 游戏 ID
     * @return 是否在白名单中
     */
    public boolean isWhitelisted(String playerName) {
        if (server == null || playerName == null || playerName.isEmpty()) {
            return false;
        }
        try {
            for (String name : server.getPlayerList().getWhiteList().getUserList()) {
                if (name.equalsIgnoreCase(playerName)) {
                    return true;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[白名单] 查询失败: {}", e.toString());
        }
        return false;
    }

    /** 白名单全部条目。 */
    public String[] getWhitelist() {
        if (server == null) {
            return new String[0];
        }
        try {
            return server.getPlayerList().getWhiteList().getUserList();
        } catch (Exception e) {
            LOGGER.warn("[白名单] 读取失败: {}", e.toString());
            return new String[0];
        }
    }

    /**
     * 执行一条服务端命令（以控制台身份）。
     *
     * <p><b>线程约束</b>：绑定命令从 WS 接收线程进来，brigadier 执行必须
     * 在服务器主线程（与 CommandExecutor 同款约束）—— 否则与 tick 循环
     * 并发读写白名单文件，轻则输出错乱、重则 whitelist.json 写坏。
     */
    private boolean setMembership(String playerName, boolean add) {
        String command = (add ? "whitelist add " : "whitelist remove ") + playerName;
        if (server == null) {
            return false;
        }
        java.util.concurrent.atomic.AtomicBoolean ok =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable task = () -> {
            try {
                Commands commands = server.getCommands();
                CommandSourceStack source = server.createCommandSourceStack();
                commands.performPrefixedCommand(source, command);
                // 新版命令不返回执行结果，直接核对原版名单。查询失败走异常分支。
                String[] names = server.getPlayerList().getWhiteList().getUserList();
                ok.set(java.util.Arrays.stream(names).anyMatch(playerName::equalsIgnoreCase) == add);
            } catch (Exception e) {
                LOGGER.warn("[白名单] 执行 '{}' 失败: {}", command, e.toString());
            }
        };
        try {
            if (server.isSameThread()) {
                task.run();
            } else {
                server.executeBlocking(task);
            }
        } catch (Exception e) {
            // 关服竞态等：executeBlocking 可能抛，统一按失败报，不假成功。
            LOGGER.warn("[白名单] 执行 '{}' 失败: {}", command, e.toString());
            return false;
        }
        // ok 只在命令执行后核对原版名单与目标状态一致时才为 true（见 task 内）。
        return ok.get();
    }
}
