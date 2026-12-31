import com.kele.serverlink.command.CommandSystem;
import com.kele.serverlink.system.BoundSystem;
import com.kele.serverlink.config.YamlConfig;
import java.nio.file.Files;
import java.util.ArrayList;

public class StatusRoutingTest {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("status-route");
        var config = new YamlConfig(root.resolve("config.yml"));
        config.load();
        var commands = new CommandSystem(config, new BoundSystem(root.resolve("bound.json")), null);
        var charts = new ArrayList<String>();
        var replies = new ArrayList<String>();
        commands.setChart((ctx, range) -> charts.add(range));
        for (boolean enabled : new boolean[]{true, false}) {
            config.set("system.online_report.enable", enabled);
            for (boolean group : new boolean[]{true, false}) {
                var ctx = new CommandSystem.Context(group, group ? "123" : "", "456", "tester", false);
                for (String cmd : new String[]{"status", "状态", "kele status", "kele.状态"}) {
                    replies.clear(); charts.clear();
                    if (!commands.execute(cmd, ctx, replies::add) || !charts.isEmpty() || replies.size()!=1
                            || !replies.get(0).contains(CommandSystem.VERSION)) {
                        throw new AssertionError(cmd + " group=" + group + " enabled=" + enabled + " charts=" + charts + " replies=" + replies);
                    }
                }
                for (String cmd : new String[]{"状态图", "服务器状态", "kele.服务器状态", "KELE 状态图"}) {
                    replies.clear(); charts.clear();
                    if (!commands.execute(cmd, ctx, replies::add)) throw new AssertionError(cmd);
                    if (group && enabled) {
                        if (!charts.equals(java.util.List.of("@status")) || !replies.isEmpty())
                            throw new AssertionError(cmd + charts + replies);
                    } else if (!charts.isEmpty() || replies.size() != 1 || replies.get(0).contains(CommandSystem.VERSION)) {
                        throw new AssertionError("服务器状态错误回落到模组状态: " + cmd + charts + replies);
                    }
                }
            }
        }
        config.set("system.online_report.enable", true);
        config.set("Kele.command_namespace", "sl");
        config.set("Kele.command_allow_short", false);
        var ctx = new CommandSystem.Context(true, "123", "456", "tester", false);
        for (String cmd : new String[]{"status", "状态", "服务器状态", "状态图", "kele.status", "slx.status", "help"}) {
            replies.clear(); charts.clear();
            if (commands.execute(cmd, ctx, replies::add) || !replies.isEmpty() || !charts.isEmpty())
                throw new AssertionError("未拦截无命名空间命令: " + cmd);
        }
        if (!commands.execute("SL.status", ctx, replies::add) || replies.size()!=1
                || !replies.get(0).contains(CommandSystem.VERSION) || !charts.isEmpty())
            throw new AssertionError("自定义命名空间的模组状态不正确");
        replies.clear();
        if (!commands.execute("sl　服务器状态", ctx, replies::add) || !replies.isEmpty()
                || !charts.equals(java.util.List.of("@status"))) throw new AssertionError("全角分隔符路由不正确");
        var copy = CommandSystem.commandListData();
        copy[0][1] = "mutated";
        if (CommandSystem.commandListData()[0][1].equals("mutated")) throw new AssertionError("命令清单副本污染原数据");
        replies.clear();
        if (!commands.execute("sl 命令列表", ctx, replies::add) || replies.size() != 1
                || !replies.get(0).contains("前缀 #sl ") || replies.get(0).contains("#命令列表 <命令名>"))
            throw new AssertionError("命名空间帮助没有给出真实可用前缀: " + replies);
        if (!commands.execute("sl 命令列表 status", ctx, replies::add) || replies.size() != 2
                || !replies.get(1).contains("命令：状态") || !replies.get(1).contains("#sl 状态"))
            throw new AssertionError("别名详情未映射到状态: " + replies);
        for (String query : new String[]{"工单 列表", "工单 待处理 2", "mcdr", "重载配置", "拉取更新"}) {
            replies.clear();
            if (!commands.execute("sl 命令列表 " + query, ctx, replies::add)
                    || replies.size() != 1 || !replies.get(0).contains("没有找到命令"))
                throw new AssertionError("普通群员看到管理员命令: " + query + " -> " + replies);
        }
        var admin = new CommandSystem.Context(true, "123", "456", "admin", true);
        replies.clear();
        if (!commands.execute("sl 命令列表 工单 待处理 2", admin, replies::add)
                || replies.size() != 1 || !replies.get(0).contains("命令：工单 列表"))
            throw new AssertionError("管理员的工单列表详情匹配错误: " + replies);
        config.set("Kele.command_allow_short", true);
        config.set("Kele.group_admin", true);
        replies.clear();
        commands.execute("命令列表", ctx, replies::add);
        String visible = String.join("\n", replies);
        if (visible.contains("mcdr") || visible.contains("重载配置") || visible.contains("工单 列表"))
            throw new AssertionError("仅受 group_admin 保护的命令错误显示给普通群员: " + visible);
        System.out.println("PASS status/chart routes, namespace, aliases, help prefix, detail priority and permissions");
    }
}
