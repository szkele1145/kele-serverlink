import com.kele.serverlink.system.UpdateChecker;

/**
 * 独立验证 UpdateChecker.checkByDate() 的真实行为（不启动 MC）。
 *
 * currentMcVersion() 里访问 net.minecraft.SharedConstants 会抛
 * NoClassDefFoundError，但被 catch(Throwable) 兜住 → 回退 "1.21.1"。
 */
public class TestCheck {
    public static void main(String[] args) {
        System.out.println("=== jar: " + TestCheck.class.getProtectionDomain()
                .getCodeSource().getLocation());
        UpdateChecker checker = new UpdateChecker();
        UpdateChecker.Result r = checker.checkByDate(null);
        System.out.println("ok = " + r.ok());
        System.out.println("--- message ---");
        System.out.println(r.message());
    }
}
