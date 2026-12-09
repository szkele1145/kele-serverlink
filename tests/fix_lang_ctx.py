# -*- coding: utf-8 -*-
"""Lang：修正重载歧义 + 增加线程级上下文语言。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\util\Lang.java"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) 当前语言：上下文优先
old = '''    /** 当前全局语言（游戏内 /kele language 改的就是它）。 */
    private static volatile String current = "zh_cn";'''
new = '''    /** 当前全局语言（游戏内 /kele language 改的就是它）。 */
    private static volatile String current = "zh_cn";

    /**
     * 线程级上下文语言（处理某条 QQ 消息期间生效）。
     *
     * <p>群内 {@code #语言 en_us} 只改**该群**的语言。如果每个文案都要
     * 手动传 langOf(groupId)，很容易漏（实测就有 #状态 还是中文）。
     * 这里在处理群消息时把语言放进 ThreadLocal，所有 {@link #t(String, Object...)}
     * 自动跟随 —— 漏不掉。
     */
    private static final ThreadLocal<String> CONTEXT = new ThreadLocal<>();

    /** 设置当前线程的语言上下文（null = 清除）。 */
    public static void setContextLanguage(String lang) {
        if (lang == null || lang.isEmpty()) {
            CONTEXT.remove();
        } else {
            CONTEXT.set(lang);
        }
    }

    /** 清除语言上下文。 */
    public static void clearContextLanguage() {
        CONTEXT.remove();
    }'''
assert old in t, 'current anchor'
t = t.replace(old, new, 1)
print("ok: context lang field")

# 2) current() 返回上下文语言
old2 = '''    /** 当前全局语言。 */
    public static String current() {
        return current;
    }'''
new2 = '''    /** 当前语言：线程上下文优先，其次全局。 */
    public static String current() {
        String ctx = CONTEXT.get();
        if (ctx != null && !ctx.isEmpty()) {
            return ctx;
        }
        return current;
    }'''
assert old2 in t, 'current() anchor'
t = t.replace(old2, new2, 1)
print("ok: current() context aware")

# 3) 修重载歧义：带语言的方法改名 tl()
old3 = '''    /**
     * 按指定语言取文本。
     *
     * <p>回退链：指定语言 → 中文 → key 本身。
     */
    public static String t(String lang, String key, Object... args) {'''
new3 = '''    /**
     * 按指定语言取文本。
     *
     * <p><b>方法名是 {@code tl} 而不是 {@code t}</b>：{@code t(String, Object...)}
     * 与 {@code t(String, String, Object...)} 存在重载歧义 ——
     * {@code t("en_us", "some.key")} 会被解析成「key=en_us, args=["some.key"]」，
     * 返回 "en_us" 而不是查表（真机踩过：#语言 直接回显语言代码）。
     *
     * <p>回退链：指定语言 → 中文 → key 本身。
     */
    public static String tl(String lang, String key, Object... args) {'''
assert old3 in t, 't(lang) anchor'
t = t.replace(old3, new3, 1)
print("ok: tl() renamed")

# 4) t(key, args) 用 current()
old4 = '''    public static String t(String key, Object... args) {
        return t(current, key, args);
    }'''
new4 = '''    public static String t(String key, Object... args) {
        return tl(current(), key, args);
    }'''
assert old4 in t, 't(key) anchor'
t = t.replace(old4, new4, 1)
print("ok: t(key) uses context")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
