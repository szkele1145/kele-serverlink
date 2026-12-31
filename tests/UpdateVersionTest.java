import com.kele.serverlink.system.UpdateChecker;
import java.util.List;

public class UpdateVersionTest {
    public static void main(String[] args) throws Exception {
        var compare = UpdateChecker.class.getDeclaredMethod("compare", String.class, String.class);
        compare.setAccessible(true);
        var versions = List.of("1.0.5", "1.1.0-alpha1", "1.1.0-beta2", "1.1.0-beta3",
                "1.1.0-beta10", "1.1.0-rc1", "1.1.0", "1.1.1-alpha1");
        for (int i=0; i<versions.size(); i++) {
            for (int j=0; j<versions.size(); j++) {
                int actual = (Integer)compare.invoke(null, "v"+versions.get(i), versions.get(j));
                if (Integer.signum(actual) != Integer.compare(i,j))
                    throw new AssertionError(versions.get(i) + " vs " + versions.get(j));
            }
        }
        System.out.println("PASS release ordering (64 pairs)");
    }
}
