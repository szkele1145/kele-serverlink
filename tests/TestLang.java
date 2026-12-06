import com.google.gson.Gson;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 验证 jar 内置中文表可读、key 正确。 */
public class TestLang {
    public static void main(String[] args) throws Exception {
        InputStream in = TestLang.class.getResourceAsStream("/keleserverlink/zh_cn.json");
        System.out.println("resource found: " + (in != null));
        if (in == null) {
            return;
        }
        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        @SuppressWarnings("unchecked")
        Map<String, String> m = new Gson().fromJson(text, Map.class);
        System.out.println("keys: " + m.size());
        for (String k : new String[]{
                "advancements.story.mine_diamond.title",
                "advancements.story.mine_diamond.description",
                "death.attack.mob",
                "entity.minecraft.piglin",
                "item.minecraft.diamond_sword"}) {
            System.out.println("  " + k + " = " + m.get(k));
        }
    }
}
