import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

/** 验证 MiniYaml 能否解析我构造的旧配置 + ConfigDiff.mergeText 输出。 */
public class TestMigrate {
    public static void main(String[] args) throws Exception {
        String user = new String(Files.readAllBytes(
                Paths.get("mod/run/config/keleserverlink/config.yml.bak")),
                java.nio.charset.StandardCharsets.UTF_8);
        String tpl = com.kele.serverlink.config.YamlConfig.defaultConfigYaml();

        Map<String, Object> oldRoot = com.kele.serverlink.config.MiniYaml.parse(user);
        System.out.println("== 旧配置解析 OK，admin_ids = "
                + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot,
                        "connector.QQ.permissions.admin_ids"));
        System.out.println("== forward_group_ids = "
                + com.kele.serverlink.config.ConfigDiff.lookup(oldRoot,
                        "connector.QQ.permissions.forward_group_ids"));

        String merged = com.kele.serverlink.config.ConfigDiff.mergeText(tpl, oldRoot);
        System.out.println("== merge 完成，长度 " + merged.length());
        // 打印合并结果里 admin_ids 附近
        for (String line : merged.split("\n")) {
            String s = line.trim();
            if (s.contains("admin_ids") || s.contains("1904062621")
                    || s.contains("forward_group_ids") || s.contains("1135458138")) {
                System.out.println("  | " + line);
            }
        }
    }
}
