import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

/** 用真实 MiniYaml 解析默认模板，定位第 26 行缩进异常。 */
public class TestTemplateParse {
    public static void main(String[] args) throws Exception {
        String text = new String(Files.readAllBytes(
                Paths.get("tests/_default_template.yaml")), StandardCharsets.UTF_8);
        // 打印带行号的原文
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            String t = s.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            System.out.println((i + 1) + " [" + s.length() + "] " + s);
        }
        try {
            Map<String, Object> m = com.kele.serverlink.config.MiniYaml.parse(text);
            System.out.println("PARSE OK, keys=" + m.keySet());
        } catch (Throwable e) {
            System.out.println("PARSE FAIL: " + e);
        }
    }
}
