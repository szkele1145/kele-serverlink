import com.kele.serverlink.command.CommandSystem;

import java.util.HashSet;
import java.util.Set;

/**
 * 命令清单与命名空间的回归测试（不依赖 Minecraft 运行环境）。
 *
 * <p>验证：
 * 1. 命令清单覆盖各功能分组，且每条都有说明和用法；
 * 2. 命名空间剥离：{@code #kele 状态} / {@code #kele.状态} → {@code 状态}，
 *    非命名空间形式原样返回；
 * 3. 清单里的命令名与代码里实际注册的命令一致（不列出并不存在的命令）。
 */
public class CommandListTest {

    private static int passed = 0;

    public static void main(String[] args) {
        if (args != null && args.length > 0) {
            args0 = args[0];
        }
        // ---- 1) 清单结构 ----
        String[][] list = CommandSystem.commandListData();
        check(list.length >= 5, "清单应至少 5 个分组");
        Set<String> groups = new HashSet<>();
        int entries = 0;
        for (String[] group : list) {
            check(group.length >= 2, "分组 " + group[0] + " 应至少有一条命令");
            check(groups.add(group[0]), "分组名不应重复: " + group[0]);
            for (int i = 1; i < group.length; i++) {
                entries++;
                String entry = group[i];
                String[] parts = entry.split("\\|", 3);
                if (parts.length != 3) {
                    throw new AssertionError("FAIL: 组=" + group[0] + " 序=" + i
                            + " 应为「命令名|作用|用法」三段，实际 " + parts.length
                            + " :: " + entry);
                }
                check(!parts[0].isBlank(), "命令名不应为空: " + entry);
                check(!parts[1].isBlank(), "作用说明不应为空: " + entry);
                check(parts[2].contains("用法："), "第三段应以「用法：」开头: " + entry);
                // 用法里必须出现以 '#' 开头的命令 token（确保说明与命令对得上）
                check(parts[2].contains("#"), "用法应包含带前缀的命令: " + entry);
            }
        }
        check(entries >= 40, "命令条目应不少于 40 条，实际 " + entries);

        // ---- 2) 命名空间剥离 ----
        check("状态".equals(CommandSystem.stripNamespace("kele 状态", "kele")), "kele 空格");
        check("状态".equals(CommandSystem.stripNamespace("kele.状态", "kele")), "kele 点号");
        check("状态".equals(CommandSystem.stripNamespace("KELE 状态", "kele")), "大小写不敏感");
        check("状态".equals(CommandSystem.stripNamespace("状态", "kele")), "非命名空间原样返回");
        check("help".equals(CommandSystem.stripNamespace("kele help", "kele")), "带参数");
        check("状态".equals(CommandSystem.stripNamespace("状态", "")), "空命名空间原样返回");
        check("keleX状态".equals(CommandSystem.stripNamespace("keleX状态", "kele")), "前缀不匹配不该剥");

        // ---- 3) 清单里的命令确实存在于代码中 ----
        // 读源码里 case 分支的命令名，确认清单没写错。
        String src = readSource();
        for (String[] group : list) {
            for (int i = 1; i < group.length; i++) {
                String[] parts = group[i].split("\\|", 3);
                String cmdName = parts[0];
                String usage = parts[2];
                // 从「用法：」后取第一个以 # 开头的命令 token
                // 注意：全角空格（U+3000）不是 \s，要一并切分
                int at = usage.indexOf("用法：");
                String tail = at >= 0 ? usage.substring(at + 3) : usage;
                String name = "";
                for (String tok : tail.split("[\\s\\u3000]+")) {
                    if (tok.startsWith("#")) {
                        name = tok.substring(1);
                        break;
                    }
                }
                if (name.isEmpty() || name.startsWith("<") || name.contains("(")) {
                    continue;
                }
                // 去掉参数占位（#待办 添加 <内容> → 待办）
                int sp = name.indexOf(' ');
                if (sp > 0) {
                    name = name.substring(0, sp);
                }
                if (!src.contains("\"" + name + "\"")) {
                    throw new AssertionError("FAIL: 清单里的命令在代码中不存在: [" + name + "]"
                            + " len=" + name.length()
                            + "（条目：" + cmdName + "，源码长度 " + src.length() + "）");
                }
                passed++;
            }
        }

        System.out.println("PASS command list / namespace (" + passed + " checks)");
    }

    private static String readSource() {
        try {
            java.util.List<String> candidates = new java.util.ArrayList<>();
            // 命令行参数优先
            if (args0 != null && !args0.isEmpty()) {
                candidates.add(args0);
            }
            String env = System.getenv("KELE_SOURCE_DIR");
            if (env != null && !env.isEmpty()) {
                candidates.add(env + "/common/src/main/java/com/kele/serverlink/command/CommandSystem.java");
            }
            candidates.add("F:/vibe coding工程/gugubot-qq-ws/common/src/main/java/com/kele/serverlink/command/CommandSystem.java");
            candidates.add("src/main/java/com/kele/serverlink/command/CommandSystem.java");
            for (String c : candidates) {
                java.io.File f = new java.io.File(c);
                if (f.isFile()) {
                    return java.nio.file.Files.readString(f.toPath());
                }
            }
            throw new AssertionError("FAIL: 找不到 CommandSystem.java（试过 " + candidates + "）");
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError("FAIL: 读不到源码: " + e);
        }
    }

    private static String args0 = null;

    private static void check(boolean ok, String msg) {
        if (!ok) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }
}
