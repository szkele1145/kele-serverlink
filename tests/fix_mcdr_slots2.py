# -*- coding: utf-8 -*-
"""槽位语义修正：按钮按出现顺序编号，#mcdr N = 上次命令 + N。

用户语义：MCDR 输出的每个按钮组件（[←]/[×]）前面自动加 (N)，
#mcdr N 执行「该按钮对应的操作」。MCDR 按钮的 clickEvent 控制台拿不到，
但 QB 类插件的按钮序号与槽位号一致 —— #mcdr N 等价于
「上次命令的第一个词 + N」（!!qb list 后回 2 → !!qb back 2 的
行为由插件自己解析：QB 允许 !!qb back 2 直接回档）。

另外：捕获输出里的编号行直接登记为槽位（保留），同时**按钮编号**
与行内槽位号对齐（[←] 出现在槽位 1 的行上 → 按钮 1 = 槽位 1）。

en_us 语言包补上提示文案。
"""
import io
import json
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


# 1) registerSlots：按钮编号 = 行内槽位号（对齐），回 N = 上次命令 + N
old_reg = '''    private void registerSlots(String groupId, String line) {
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
    }'''
new_reg = '''    private void registerSlots(String groupId, String line) {
        if (groupId == null || lastMcdrPrefix == null) {
            return;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\\\s*\\\\[?(\\\\d{1,3})\\\\]?[.)）]?\\\\s*(\\\\S.*)$").matcher(line);
        if (!m.matches()) {
            return;
        }
        int n = Integer.parseInt(m.group(1));
        if (n < 1 || n > 50) {
            return;
        }
        // **编号 = 槽位号**：MCDR 按钮组件（[←]/[×]）的点击命令拿不到
        // （clickEvent 只在客户端），但 QB 类插件的按钮号与槽位号一致。
        // #mcdr N → 「上次命令的第一个词 + N」：
        //   !!qb list 后回 2 → !!qb 2（QB 自会处理 back/del 语义；
        //   要精确区分回档/删除，用 mcdr.slot_actions 配模板）
        // 可选模板（分号分隔）：load=!!qb back {n}; del=!!qb del {n}
        String tpl = config.getString("mcdr.slot_actions", "");
        java.util.LinkedHashMap<Integer, java.util.Map<String, String>> slots =
                mcdrActionSlots.computeIfAbsent(groupId,
                        k -> new java.util.LinkedHashMap<>());
        java.util.Map<String, String> byN = slots.computeIfAbsent(n,
                k -> new java.util.LinkedHashMap<>());
        String base = lastMcdrPrefix;
        boolean hasButtons = java.util.regex.Pattern
                .compile("\\\\[(←|×|✓|<-|x)\\\\]").matcher(line).find();
        if (hasButtons && !tpl.isEmpty()) {
            if (tpl.toLowerCase().contains("load=")) {
                String c = regexFirst(tpl, "load");
                if (c != null) {
                    byN.put("load", c.replace("{n}", String.valueOf(n)));
                }
            }
            if (tpl.toLowerCase().contains("del=")) {
                String c = regexFirst(tpl, "del");
                if (c != null) {
                    byN.put("del", c.replace("{n}", String.valueOf(n)));
                }
            }
        }
        byN.putIfAbsent("", base + " " + n);
        // 同步旧表（findSlot 回退用）
        java.util.LinkedHashMap<Integer, String> simple =
                mcdrSlots.computeIfAbsent(groupId, k -> new java.util.LinkedHashMap<>());
        simple.put(n, byN.getOrDefault("", base + " " + n));
        while (simple.size() > 50) {
            Integer first = simple.keySet().iterator().next();
            simple.remove(first);
        }
    }'''
if old_reg in t:
    t = t.replace(old_reg, new_reg, 1)
    print("  ok: registerSlots simplified")
else:
    print("  !! MISS: registerSlots")

# 2) 语言包补提示
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"
zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
zh.setdefault("mcdr.slot.hint",
              "回复 #mcdr <编号> 执行对应操作；回档/删除可用 mcdr.slot_actions 精确映射")
en.setdefault("mcdr.slot.hint",
              "Reply #mcdr <number> to run it; use mcdr.slot_actions for load/delete mapping")
for n, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + n, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("  ok: lang hint")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
