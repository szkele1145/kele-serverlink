package com.kele.serverlink.system;

import com.kele.serverlink.util.KeleFileLog;
import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.mc.CommandExecutor;
import com.kele.serverlink.util.Lang;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 启动指令（原版 {@code StartupCommandSystem} 的等价实现）。
 *
 * <p>开服后按顺序执行一组配置好的服务器命令（如活动开关、世界规则、
 * 定时任务初始化），避免每次重启手打。也可用 {@code #启动指令} 手动执行。
 *
 * <h2>为什么不复用 #执行 的黑名单</h2>
 * 启动指令来自**服务器管理员配置文件**（不是 QQ 消息），与「QQ 远程执行」
 * 的信任级别不同 —— 但为了避免配置抄错导致关服，仍拒绝 {@code stop} 类
 * 命令（{@link CommandExecutor} 自带黑名单，这里直接复用它）。
 */
public final class StartupCommands {

    private static final KeleFileLog LOGGER = KeleFileLog.get("KeleServerLink/Startup");

    private final YamlConfig config;
    private final Supplier<MinecraftServer> serverSupplier;
    private final Supplier<CommandExecutor> executorSupplier;

    public StartupCommands(YamlConfig config, Supplier<MinecraftServer> serverSupplier,
                           Supplier<CommandExecutor> executorSupplier) {
        this.config = config;
        this.serverSupplier = serverSupplier;
        this.executorSupplier = executorSupplier;
    }

    /** 是否启用。 */
    public boolean enabled() {
        return config.getBoolean("system.startup_command.enable", false);
    }

    /** 配置里的命令列表（保持顺序）。 */
    public List<String> commands() {
        return config.getIdList("system.startup_command.commands");
    }

    /**
     * 执行全部启动指令。
     *
     * @return 每个命令的执行结果摘要（成功数 / 失败数）
     */
    public String executeAll() {
        if (!enabled()) {
            return Lang.t("k.f4b323fe67");
        }
        List<String> list = commands();
        if (list.isEmpty()) {
            return Lang.t("k.33ad9a8ea8");
        }
        MinecraftServer server = serverSupplier.get();
        CommandExecutor executor = executorSupplier.get();
        if (server == null || executor == null) {
            return Lang.t("k.b235ccce2a");
        }
        int ok = 0;
        int fail = 0;
        List<String> failures = new ArrayList<>();
        // 主线程执行：开服事件本身在主线程，直接执行避免 executeBlocking 自锁
        for (String cmd : list) {
            try {
                // 输出上限 4000 字符：启动指令通常很短，超长输出只记前段
                String out = executor.executeAndCapture(cmd, 4000);
                ok++;
                LOGGER.info("[启动指令] 执行成功: {} -> {}", cmd,
                        out == null || out.isEmpty() ? Lang.t("k.0db70862bf") : out.strip());
            } catch (Exception e) {
                fail++;
                failures.add(cmd + " (" + e.getMessage() + ")");
                LOGGER.warn("[启动指令] 执行失败: {} -> {}", cmd, e.toString());
            }
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.60680d2b78")).append(ok);
        if (fail > 0) {
            sb.append(Lang.t("k.234d9bfe23")).append(fail).append('\n');
            for (String f : failures) {
                sb.append("· ").append(f).append('\n');
            }
        }
        return sb.toString().trim();
    }

    /** 命令：{@code #启动指令 [列表|执行]}。 */
    public String handleCommand(String args, boolean isAdmin) {
        String arg = args == null ? "" : args.trim();
        if (arg.isEmpty() || arg.equals("列表") || arg.equals("list")) {
            List<String> list = commands();
            if (list.isEmpty()) {
                return Lang.t("k.c9269f9d8f");
            }
            StringBuilder sb = new StringBuilder(Lang.t("k.e1c6422e84"))
                    .append(enabled() ? Lang.t("k.392cd8a681") : Lang.t("k.7861b78de6")).append("）：\n");
            int i = 1;
            for (String c : list) {
                sb.append(i++).append(". ").append(c).append('\n');
            }
            return sb.toString().trim();
        }
        if (arg.equals("执行") || arg.equals("run")) {
            if (!isAdmin) {
                return Lang.t("k.d16071791f");
            }
            return executeAll();
        }
        return Lang.t("k.b56ecccb5f");
    }
}
