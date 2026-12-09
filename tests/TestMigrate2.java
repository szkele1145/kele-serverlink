import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

/** 打印 mergeText 输出的 permissions 段。 */
public class TestMigrate2 {
    public static void main(String[] args) throws Exception {
        String user = new String(Files.readAllBytes(
                Paths.get("mod/run/config/keleserverlink/config.yml.bak")),
                StandardCharsets.UTF_8);
        String tpl = com.kele.serverlink.config.YamlConfig.defaultConfigYaml();
        Map<String, Object> oldRoot = com.kele.serverlink.config.MiniYaml.parse(user);

        String merged = com.kele.serverlink.config.ConfigDiff.mergeText(tpl, oldRoot);
        String[] mm = merged.split("\n");
        for (int i = 0; i < mm.length; i++) {
            if (mm[i].contains("permissions:")) {
                for (int j = i; j < Math.min(i + 20, mm.length); j++) {
                    System.out.println("|" + j + "[" + mm[j] + "]");
                }
                break;
            }
        }
        System.out.println("=== chat_templates 段 ===");
        for (int i = 0; i < mm.length; i++) {
            if (mm[i].contains("chat_templates:")) {
                for (int j = i; j < Math.min(i + 8, mm.length); j++) {
                    System.out.println("|" + j + "[" + mm[j] + "]");
                }
                break;
            }
        }
    }
}
