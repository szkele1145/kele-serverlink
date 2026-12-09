import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

/** 打印 mergeText 里 admin_ids 键的整个处理上下文。 */
public class TestMergeDebug2 {
    public static void main(String[] args) throws Exception {
        String user = new String(Files.readAllBytes(
                Paths.get("mod/run/config/keleserverlink/config.yml.bak")),
                java.nio.charset.StandardCharsets.UTF_8);
        String tpl = com.kele.serverlink.config.YamlConfig.defaultConfigYaml();
        Map<String, Object> oldRoot = com.kele.serverlink.config.MiniYaml.parse(user);

        String merged = com.kele.serverlink.config.ConfigDiff.mergeText(tpl, oldRoot);
        String[] out = merged.split("\n");
        for (int i = 0; i < out.length; i++) {
            if (out[i].trim().startsWith("admin_ids:")
                    || out[i].trim().startsWith("forward_group_ids:")
                    || out[i].trim().startsWith("group_ids:")) {
                System.out.println("OUT +" + (i + 1) + ": [" + out[i] + "]");
                for (int j = i + 1; j < Math.min(i + 4, out.length); j++) {
                    System.out.println("    [" + out[j] + "]");
                }
            }
        }
        System.out.println("---");
        // lookup 直接测
        Object v = com.kele.serverlink.config.ConfigDiff.lookupWithAlias(oldRoot,
                "connector.QQ.permissions.admin_ids");
        System.out.println("lookupWithAlias admin_ids = "
                + (v == null ? "null" : v.getClass().getSimpleName() + " " + v));
    }
}
