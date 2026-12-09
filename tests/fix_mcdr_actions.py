# -*- coding: utf-8 -*-
"""槽位解析升级：识别 [←]/[×] 动作按钮，(1)[←] 直观化，数字+动作符号精确执行。"""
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


# ---------- 1) handleMcdr：数字+动作（1← / 1× / 1<- / 1x）----------
rep('''        String cmd = args.trim();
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
        String name = config.getString("mcdr.executor_name", "KeleBot");''',
    '''        String cmd = args.trim();
        // **数字[+动作] → 执行槽位命令**
        // 支持：1 / 1← / 1<- / 1× / 1x / 1✓（动作可选）
        // 槽位来自上次捕获输出的编号行；带动作时查动作表（更精确，
        // 如 !!qb list 的 (1)[←] 回档 vs (1)[×] 删除）
        java.util.regex.Matcher slotM = java.util.regex.Pattern
                .compile("^(\\\\d{1,3})\\\\s*(←|<-|×|x|✓|del|load)?$", 2)
                .matcher(cmd);
        if (slotM.matches()) {
            int n = Integer.parseInt(slotM.group(1));
            String action = slotM.group(2) == null ? "" : slotM.group(2).trim();
            String norm = action.isEmpty() ? ""
                    : (action.startsWith("←") || action.equalsIgnoreCase("<-") ? "load"
                       : (action.equals("×") || action.equalsIgnoreCase("x") ? "del" : "other"));
            String mapped = findSlot(ctx.groupId, n, norm);
            if (mapped == null) {
                reply.accept(Lang.t("k.6f080f2f3e"));
                return true;
            }
            reply.accept(Lang.t("k.8cbdf774bb") + mapped);
            executeMcdr(mapped, ctx.groupId);
            return true;
        }
        String name = config.getString("mcdr.executor_name", "KeleBot");''', "numeric+action")

# ---------- 2) findSlot：按动作查槽位 ----------
rep('''    /**
     * 从捕获行里解析「编号条目」登记成槽位。
     *
     * <p>匹配 {@code 1. xxx} / {@code 1) xxx} / {@code [1] xxx} / {@code #1 xxx}。
     * 条目内容是什么语义 mod 不知道 —— 槽位命令按用户当前上下文补全：
     * 记住上次执行的 MCDR 命令前缀，编号行补成 {@code <前缀> <编号参数>}，
     * 例如 {@code !!qb list} 的输出里回 "1" → 执行 {@code !!qb 1}。
     * （真正的语义映射做不到 —— MCDR 插件输出没有标准 schema。）
     */''',
    '''    /**
     * 按编号（+可选动作）查槽位命令。
     *
     * <p>动作匹配顺序：精确动作表（load/del）→ 无动作槽位。
     */
    private String findSlot(String groupId, int n, String action) {
        java.util.LinkedHashMap<Integer, java.util.Map<String, String>> slots =
                mcdrActionSlots.get(groupId);
        if (slots != null) {
            java.util.Map<String, String> byN = slots.get(n);
            if (byN != null) {
                if (!action.isEmpty() && byN.containsKey(action)) {
                    return byN.get(action);
                }
                if (byN.containsKey("")) {
                    return byN.get("");
                }
                // 任取一个（同编号多动作时，无动作回复默认第一个）
                return byN.values().iterator().next();
            }
        }
        // 回退旧表
        java.util.LinkedHashMap<Integer, String> simple = mcdrSlots.get(groupId);
        return simple == null ? null : simple.get(n);
    }

    /**
     * 从捕获行里解析「编号 + 动作按钮」登记成槽位。
     *
     * <p><b>识别 MCDR 插件的通用点击组件</b>：行内 {@code [←]}（回档/加载）、
     * {@code [×]}（删除）、{@code [✓]} 等。登记成 (数字 → 动作 → 原始命令)，
     * 用户回 {@code 1←} 就执行对应动作。
     *
     * <p>槽位命令构造：MCDR 的点击组件实际是 hover/click 事件（聊天组件），
     * 控制台只有显示文本 —— 拿不到真实点击命令。所以按**可执行的猜测**：
     * 上次命令 + 编号 + 动作词（如 {@code !!qb list} 后 {@code 1←} →
     * {@code !!qb backup load 1}）。配合 mcdr.slot_patterns 可自定义正则映射。
     */''', "findSlot doc")

# ---------- 3) registerSlots 重写：解析动作按钮 ----------
old_reg = '''    private void registerSlots(String groupId, String line) {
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
    }'''
new_reg = '''    private void registerSlots(String groupId, String line) {
        if (groupId == null || lastMcdrPrefix == null) {
            return;
        }
        // 行内动作按钮：[←] / [×] / [✓]（MCDR 插件通用组件）
        java.util.regex.Matcher btn = java.util.regex.Pattern
                .compile("\\\\[(←|×|✓|<-|x|del|load)\\\\]", 2).matcher(line);
        boolean hasButtons = btn.find();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\\\s*\\\\[?(\\\\d{1,3})\\\\]?[.)）]?\\\\s*(\\\\S.*)$").matcher(line);
        if (!m.matches()) {
            return;
        }
        int n = Integer.parseInt(m.group(1));
        if (n < 1 || n > 50) {
            return;
        }
        String desc = m.group(2);
        String base = lastMcdrPrefix;
        // 用用户配置的动作模板映射（mcdr.slot_actions），没有就用通用猜测
        // 模板形如：load=!!qb backup load {slot}; del=!!qb backup del {slot}
        String tpl = config.getString("mcdr.slot_actions", "");
        java.util.LinkedHashMap<Integer, java.util.Map<String, String>> slots =
                mcdrActionSlots.computeIfAbsent(groupId,
                        k -> new java.util.LinkedHashMap<>());
        java.util.Map<String, String> byN = slots.computeIfAbsent(n,
                k -> new java.util.LinkedHashMap<>());
        if (hasButtons && !tpl.isEmpty()) {
            // 每个按钮对应一个动作
            btn.reset();
            java.util.List<String> acts = new java.util.ArrayList<>();
            while (btn.find()) {
                String a = btn.group(1).toLowerCase();
                acts.add(a.startsWith("←") || a.equals("<-") || a.equals("load") ? "load"
                        : (a.equals("×") || a.equalsIgnoreCase("x") || a.equals("del") ? "del"
                           : "other"));
            }
            for (String act : acts) {
                String cmdT = regexFirst(tpl, act);
                if (cmdT != null) {
                    byN.put(act, cmdT.replace("{slot}", String.valueOf(n))
                            .replace("{n}", String.valueOf(n)));
                }
            }
            // 无动作默认
            byN.putIfAbsent("", base + " " + n);
        } else {
            // 无按钮或没配模板 → 旧逻辑（前缀+编号）
            byN.put("", base + " " + n);
        }
        // 同步旧表（兼容 findSlot 回退）
        java.util.LinkedHashMap<Integer, String> simple =
                mcdrSlots.computeIfAbsent(groupId, k -> new java.util.LinkedHashMap<>());
        simple.put(n, byN.getOrDefault("", base + " " + n));
        while (simple.size() > 50) {
            Integer first = simple.keySet().iterator().next();
            simple.remove(first);
        }
    }

    /** 从 "load=...; del=..." 形式的配置里取某个动作的命令模板。 */
    private static String regexFirst(String tpl, String action) {
        for (String part : tpl.split("[;；]")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            if (part.substring(0, eq).trim().equalsIgnoreCase(action)) {
                return part.substring(eq + 1).trim();
            }
        }
        return null;
    }'''
if old_reg in t:
    t = t.replace(old_reg, new_reg, 1)
    print("  ok: registerSlots rewritten")
else:
    print("  !! MISS: registerSlots")

# ---------- 4) 字段：动作槽位表 ----------
rep('''    private final java.util.Map<String, java.util.LinkedHashMap<Integer, String>> mcdrSlots =
            new java.util.concurrent.ConcurrentHashMap<>();''',
    '''    private final java.util.Map<String, java.util.LinkedHashMap<Integer, String>> mcdrSlots =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 动作槽位表：群号 → (编号 → (动作 → 命令))。 */
    private final java.util.Map<String,
            java.util.LinkedHashMap<Integer, java.util.Map<String, String>>> mcdrActionSlots =
            new java.util.concurrent.ConcurrentHashMap<>();''', "action slots field")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
