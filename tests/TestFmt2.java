import com.kele.serverlink.util.Lang;
public class TestFmt2 {
    public static void main(String[] a) throws Exception {
        System.out.println("current=" + Lang.current());
        System.out.println("t1=" + Lang.t("cmd.lang.switched", "en_us"));
        System.out.println("fmt=" + String.format("Language switched to: {0}", "en_us"));
        System.out.println("tl=" + Lang.tl("en_us", "cmd.lang.switched", "en_us"));
        // 直接反射看 BUILTIN
        java.lang.reflect.Field f = Lang.class.getDeclaredField("BUILTIN");
        f.setAccessible(true);
        java.util.Map m = (java.util.Map) f.get(null);
        System.out.println("BUILTIN keys=" + m.keySet());
        System.out.println("en pack=" + ((java.util.Map) m.get("en_us")).get("cmd.lang.switched"));
    }
}
