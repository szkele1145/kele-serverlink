import com.kele.serverlink.util.Lang;
public class TestFmt {
    public static void main(String[] a) {
        System.out.println("[" + Lang.t("cmd.lang.switched", "en_us") + "]");
        System.out.println("[" + Lang.tl("en_us", "cmd.lang.switched", "en_us") + "]");
        System.out.println("[" + Lang.tl("en_us", "cmd.lang.current", "en_us", "zh_cn") + "]");
    }
}
