# -*- coding: utf-8 -*-
"""#mcdr 数字槽位：捕获输出时登记「数字 → 命令」，#mcdr <n> 执行。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 字段：每个群的槽位表（数字 → 完整命令）
rep('''    private volatile String mcdrCaptureGroup;
    private volatile long mcdrCaptureUntil;
    private final StringBuilder mcdrCaptureBuf = new StringBuilder();''',
    '''    private volatile String mcdrCaptureGroup;
    private volatile long mcdrCaptureUntil;
    private final StringBuilder mcdrCaptureBuf = new StringBuilder();

    /**
     * 各群的数字槽位表：{@code 群号 → (数字 → 完整 MCDR 命令)}。
     *
     * <p>来自捕获输出的「编号行」（如 {@code 1. slot1 ...}）—— 用户回复
     * {@code #mcdr 1} 就执行对应命令（像广播系统的「立即」一样用数字代替）。
     * 上限 50 条/群，超了丢最旧的。
     */
    private final java.util.Map<String, java.util.LinkedHashMap<Integer, String>> mcdrSlots =
            new java.util.concurrent.ConcurrentHashMap<>();''', "slots field")

# 2) handleMcdr：纯数字 → 查槽位执行
rep('''        String cmd = args.trim();
        String name = config.getString("mcdr.executor_name", "KeleBot");''',
    '''        String cmd = args.trim();
        // **纯数字 → 执行槽位命令**（来自上次捕获输出的编号行）
        if (cmd.matches("\\\\d{1,3}")) {
            java.util.LinkedHashMap<Integer, String> slots =
                    mcdrSlots.get(ctx.groupId);
            if (slots == null || slots.isEmpty()) {
                reply.accept(Lang.t("k.60d3f3cf4a"));
                return true;
            }
            String mapped = slots.get(Integer.parseInt(cmd));
            if (mapped == null) {
                reply.accept(Lang.t("k.6f080f2f3e"));
                return true;
            }
            reply.accept(Lang.t("k.8cbdf774bb") + mapped);
            executeMcdr(mapped, ctx.groupId);
            return true;
        }
        String name = config.getString("mcdr.executor_name", "KeleBot");''', "numeric slot exec")

# 3) executeMcdr：把原来的伪造输出抽出来复用
rep('''        // **结果回传（控制台捕获）**：mod 重定向了 System.out，MCDR 及
        // 所有插件的输出都会流经 ConsoleTee。命令发出后开 10 秒捕获窗，
        // 期间的控制台输出发回发起群 —— 通用方案，任何插件无需适配。
        startMcdrCapture(ctx.groupId);
        System.out.println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;
    }''',
    '''        // **结果回传（控制台捕获）**：mod 重定向了 System.out，MCDR 及
        // 所有插件的输出都会流经 ConsoleTee。命令发出后开 10 秒捕获窗，
        // 期间的控制台输出发回发起群 —— 通用方案，任何插件无需适配。
        executeMcdr(cmd, ctx.groupId);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;
    }

    /** 伪造玩家聊天输出让 MCDR 执行命令，并开启输出捕获窗。 */
    private void executeMcdr(String cmd, String groupId) {
        String name = config.getString("mcdr.executor_name", "KeleBot");
        String time = java.time.LocalTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
        startMcdrCapture(groupId);
        System.out.println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);
    }''', "executeMcdr extract")

# 4) onConsoleLine：解析编号行登记槽位
rep('''        synchronized (mcdrCaptureBuf) {
            if (mcdrCaptureBuf.length() < 3500) {
                mcdrCaptureBuf.append(line).append('\\n');
            }
        }
    }''',
    '''        synchronized (mcdrCaptureBuf) {
            if (mcdrCaptureBuf.length() < 3500) {
                mcdrCaptureBuf.append(line).append('\\n');
            }
        }
        registerSlots(g, line);
    }

    /**
     * 从捕获行里解析「编号条目」登记成槽位。
     *
     * <p>匹配 {@code 1. xxx} / {@code 1) xxx} / {@code [1] xxx} / {@code #1 xxx}。
     * 条目内容是什么语义 mod 不知道 —— 槽位命令按用户当前上下文补全：
     * 记住上次执行的 MCDR 命令前缀，编号行补成 {@code <前缀> <编号参数>}，
     * 例如 {@code !!qb list} 的输出里回 "1" → 执行 {@code !!qb 1}。
     * （真正的语义映射做不到 —— MCDR 插件输出没有标准 schema。）
     */
    private void registerSlots(String groupId, String line) {
        if (groupId == null || lastMcdrPrefix == null) {
            return;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\\\s*\\\\[?(\\\\d{1,3})\\\\]?[.)）]?\\\\s+(\\\\S.*)$").matcher(line);
        if (!m.matches()) {
            return;
        }
        int n = Integer.parseInt(m.group(1));
        if (n < 1 || n > 50) {
            return;
        }
        // 槽位命令 = 上次执行的命令 + 数字（如 !!qb list 后回 1 → !!qb 1）
        java.util.LinkedHashMap<Integer, String> slots =
                mcdrSlots.computeIfAbsent(groupId, k -> new java.util.LinkedHashMap<>());
        slots.put(n, lastMcdrPrefix + " " + m.group(2));
        while (slots.size() > 50) {
            Integer first = slots.keySet().iterator().next();
            slots.remove(first);
        }
    }''', "register slots")

# 5) 记住上次执行的命令前缀（第一个词）
rep('''    /** 伪造玩家聊天输出让 MCDR 执行命令，并开启输出捕获窗。 */
    private void executeMcdr(String cmd, String groupId) {''',
    '''    /** 上次执行的 MCDR 命令的第一个词（用于槽位命令补全）。 */
    private volatile String lastMcdrPrefix;

    /** 伪造玩家聊天输出让 MCDR 执行命令，并开启输出捕获窗。 */
    private void executeMcdr(String cmd, String groupId) {
        // 记住命令前缀（第一个词），槽位回数字时补全用
        String head = cmd.split("\\\\s+")[0];
        lastMcdrPrefix = head;
        String name = config.getString("mcdr.executor_name", "KeleBot");''', "remember prefix")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
