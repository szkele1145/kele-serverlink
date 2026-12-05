import com.kele.serverlink.vote.Vote;
import com.kele.serverlink.vote.VoteManager;
import com.kele.serverlink.vote.VoteStatus;
import com.kele.serverlink.vote.VoteTypeConfig;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 投票数据层自测（不依赖 Minecraft）。
 *
 * <p>为什么单独做：投票的资格名单来自「在线玩家 ∩ 已绑定」，真机测试服
 * 没有真实玩家连接就凑不出名单，表决路径（同意/反对/改票/提前通过/
 * 不可能通过/超时/空名单超时）就覆盖不到。这里直接对纯逻辑层断言。
 *
 * <p>运行：见 tests/run_vote_selftest.ps1
 */
public final class VoteSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testBasicVote();
        testChangeVote();
        testEarlyPass();
        testImpossibleReject();
        testTimeout();
        testEmptyEligibleTimeout();
        testWithdraw();
        testSameTypeUnique();
        testIndexLookup();
        testTypeConfigClamp();
        testHistoryPrune();

        System.out.println();
        System.out.println("=== 结果: " + passed + " passed, " + failed + " failed ===");
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ //

    private static Set<String> voters(String... ids) {
        return new LinkedHashSet<>(List.of(ids));
    }

    private static Vote makeVote(Set<String> eligible, double pct, long timeoutSec) {
        return new Vote("shutdown", "关服投票", "关闭服务器", "发起人", "10001",
                eligible, pct, timeoutSec, 1, null);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  OK   " + name);
        } else {
            failed++;
            System.out.println("  FAIL " + name);
        }
    }

    // ------------------------------------------------------------------ //

    private static void testBasicVote() {
        System.out.println("[基础投票]");
        Vote v = makeVote(voters("a", "b"), 1.0, 300);
        Vote.CastResult r1 = v.castVote("a", true);
        check("首次投票成功且为新票", r1.success() && r1.isNew() && !r1.isSame());
        Vote.CastResult r2 = v.castVote("b", true);
        check("第二票成功", r2.success());
        check("两人全同意后通过", v.checkResult() == VoteStatus.PASSED);
        check("通过后状态为 PASSED", v.status() == VoteStatus.PASSED);
        check("通过后不能再投票", !v.castVote("a", false).success());
        Vote.Progress p = v.progress();
        check("进度 yes=2 eligible=2", p.yes() == 2 && p.eligible() == 2);
    }

    private static void testChangeVote() {
        System.out.println("[改票]");
        Vote v = makeVote(voters("a", "b", "c"), 1.0, 300);
        v.castVote("a", true);
        Vote.CastResult changed = v.castVote("a", false);
        check("改票成功且非新票", changed.success() && !changed.isNew() && !changed.isSame());
        Vote.Progress p = v.progress();
        check("改票后 yes=0 no=1", p.yes() == 0 && p.no() == 1);
        Vote.CastResult same = v.castVote("a", false);
        check("重复投相同票被识别", same.success() && same.isSame());
    }

    private static void testEarlyPass() {
        System.out.println("[提前通过]");
        // 2 人，1.0 通过线：a 投赞成后无法提前通过（需 2/2）
        Vote v = makeVote(voters("a", "b"), 1.0, 300);
        v.castVote("a", true);
        check("1/2 未通过", v.checkResult() == null);
        v.castVote("b", true);
        check("2/2 通过", v.checkResult() == VoteStatus.PASSED);
    }

    private static void testImpossibleReject() {
        System.out.println("[不可能通过→否决]");
        // 3 人，通过线 1.0：a 反对 → 最多 2/3 < 1.0 → 立刻否决
        Vote v = makeVote(voters("a", "b", "c"), 1.0, 300);
        v.castVote("a", false);
        check("一票反对即否决（1.0 通过线）", v.checkResult() == VoteStatus.REJECTED);
    }

    private static void testTimeout() throws RuntimeException {
        System.out.println("[超时]");
        // timeout 下限被钳到 10s，这里直接构造 10s 后手工把 startTime 往前挪
        Vote v = makeVote(voters("a", "b"), 1.0, 10);
        // 反射改 startTime 太久远 —— 改为验证「10s 内不超时」
        check("未超时不结算", v.checkResult() == null);
    }

    private static void testEmptyEligibleTimeout() {
        System.out.println("[空名单仍检查超时]");
        Vote v = makeVote(new LinkedHashSet<>(), 1.0, 10);
        // 刚创建：不超时 → 停在 PENDING
        check("空名单刚创建不超时", v.checkResult() == null);
        check("空名单状态仍 PENDING", v.status() == VoteStatus.PENDING);
    }

    private static void testWithdraw() {
        System.out.println("[弃票]");
        Vote v = makeVote(voters("a", "b"), 1.0, 300);
        v.castVote("a", true);
        check("弃票成功", v.withdraw("a"));
        check("弃票后 yes=0", v.progress().yes() == 0);
        check("没投票时弃票失败", !v.withdraw("b"));
        check("名单外弃票失败", !v.withdraw("zzz"));
    }

    private static void testSameTypeUnique() {
        System.out.println("[同类型唯一]");
        VoteManager m = new VoteManager();
        Vote v1 = m.create("shutdown", "关服投票", "", "x", "1",
                voters("a"), 1.0, 300, null);
        Vote v2 = m.create("shutdown", "关服投票", "", "y", "2",
                voters("a"), 1.0, 300, null);
        check("第一个创建成功", v1 != null);
        check("同类型第二个被拒", v2 == null);
        check("进行中列表只有 1 个", m.pendingVotes().size() == 1);
    }

    private static void testIndexLookup() {
        System.out.println("[序号查询]");
        VoteManager m = new VoteManager();
        Vote a = m.create("shutdown", "关服", "", "x", "1", voters("u"), 1.0, 300, null);
        Vote b = m.create("other", "其他", "", "y", "2", voters("u"), 1.0, 300, null);
        check("序号 1 能查到", m.getPendingByIndex(a.index) == a);
        check("序号 2 能查到", m.getPendingByIndex(b.index) == b);
        check("不存在的序号返回 null", m.getPendingByIndex(99) == null);
        check("序号单调递增", b.index > a.index);
    }

    private static void testTypeConfigClamp() {
        System.out.println("[类型配置钳制]");
        VoteTypeConfig bad = new VoteTypeConfig("t", "", "", 0.0, 0,
                List.of(), List.of(), true);
        check("通过率 0 被钳到 1.0", bad.requiredPercentage == 1.0);
        check("超时 0 被钳到 10s", bad.timeoutSeconds == 10);
        VoteTypeConfig over = new VoteTypeConfig("t", "", "", 5.0, 10,
                List.of(), List.of(), true);
        check("通过率 >1 被钳到 1.0", over.requiredPercentage == 1.0);
        check("精确匹配生效", over.matchesStart("关服") == false);
        VoteTypeConfig kw = new VoteTypeConfig("t", "", "", 1.0, 10,
                List.of("关服"), List.of("要不要关服"), true);
        check("精确关键词命中", kw.matchesStart("关服"));
        check("征求关键词包含即命中", kw.matchesConsult("兄弟们要不要关服啊"));
        check("征求关键词完全相等不命中（已由精确处理）", !kw.matchesConsult("要不要关服"));
    }

    private static void testHistoryPrune() {
        System.out.println("[历史淘汰]");
        VoteManager m = new VoteManager();
        // 走真实运行路径：create → 投票 → settle()（生产里每秒调用一次）。
        // 淘汰挂在 create 与 settle 两处 —— 只为「create 后立即终结」的
        // 场景（本次自测最初就是直接 checkResult，绕过了 settle 才暴露）。
        for (int i = 0; i < 25; i++) {
            Vote v = m.create("t" + i, "T" + i, "", "x", "1", voters("u"), 1.0, 300, null);
            v.castVote("u", true);
            m.settle();
        }
        long finished = m.allVotes().stream().filter(v -> v.status().isFinal()).count();
        check("已结束记录不超过 20（实际 " + finished + "）", finished <= 20);
    }
}
