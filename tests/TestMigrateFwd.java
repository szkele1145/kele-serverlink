import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

/** 只测 forward_group_ids 的迁移。 */
public class TestMigrateFwd {
    public static void main(String[] args) throws Exception {
        String user = new String(Files.readAllBytes(
                Paths.get("mod/run/config/keleserverlink/config.yml.bak")),
                java.nio.charset.StandardCharsets.UTF_8);
        String tpl = com.kele.serverlink.config.YamlConfig.defaultConfigYaml();
        Map<String, Object> oldRoot = com.kele.serverlink.config.MiniYaml.parse(user);

        System.out.println("bak has forward_group_ids = "
                + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot,
                        "connector.QQ.permissions.forward_group_ids"));
        System.out.println("lookup connector.QQ.permissions.admin_ids = " + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot, "connector.QQ.permissions.admin_ids"));
        System.out.println("lookup connector.QQ.permissions.forward_group_ids = " + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot, "connector.QQ.permissions.forward_group_ids"));
        System.out.println("oldRoot keys = " + oldRoot.keySet());
        Object qq = com.kele.serverlink.config.ConfigDiff.lookup(oldRoot, "connector.QQ");
        System.out.println("connector.QQ = " + qq);
        System.out.println("bak has group_ids = "
                + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot,
                        "connector.QQ.permissions.group_ids"));

        // 打印 bak 里 permissions 附近原文
        for (String line : user.split("\n")) {
            if (line.contains("forward_group_ids") || line.contains("1135458138")
                    || line.contains("group_ids")) {
                System.out.println("  bak| " + line);
            }
        }
    }
}
