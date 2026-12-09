import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/** 调试 mergeText 的列表分支。 */
public class TestMergeDebug {
    public static void main(String[] args) throws Exception {
        String user = new String(Files.readAllBytes(
                Paths.get("mod/run/config/keleserverlink/config.yml.bak")),
                java.nio.charset.StandardCharsets.UTF_8);
        String tpl = com.kele.serverlink.config.YamlConfig.defaultConfigYaml();
        Map<String, Object> oldRoot = com.kele.serverlink.config.MiniYaml.parse(user);

        // 找到模板里 admin_ids: 的行号和上下文
        String[] lines = tpl.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().startsWith("admin_ids:")) {
                System.out.println("template line " + (i + 1) + ": [" + lines[i] + "]");
                for (int j = i + 1; j < Math.min(i + 5, lines.length); j++) {
                    System.out.println("  +" + (j + 1) + " indent=" + indent(lines[j])
                            + " [" + lines[j] + "]");
                }
                break;
            }
        }
        // 直接调用 scanLeafPaths 看有没有 admin_ids 路径
        java.util.Set<String> defPaths =
                com.kele.serverlink.config.ConfigDiff.scanLeafPaths(tpl);
        System.out.println("tpl has permissions.admin_ids leaf: "
                + defPaths.contains("connector.QQ.permissions.admin_ids"));
        java.util.Set<String> userPaths =
                com.kele.serverlink.config.ConfigDiff.scanLeafPaths(user);
        System.out.println("user has permissions.admin_ids leaf: "
                + userPaths.contains("connector.QQ.permissions.admin_ids"));
    }

    static int indent(String s) {
        int n = 0;
        while (n < s.length() && s.charAt(n) == ' ') {
            n++;
        }
        return n;
    }
}
