# -*- coding: utf-8 -*-
"""#mcdr install 加二次确认：第一次问「确认安装？回复 y」，第二次才装。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''            if (cmd.equalsIgnoreCase("install") || cmd.equalsIgnoreCase("y")
                    || cmd.equals("安装") || cmd.equals("确认")) {
                reply.accept(installBridgePlugin());
                return true;
            }'''
new = '''            // **二次确认**：第一次 install → 问 y；第二次 y → 真装
            if (cmd.equalsIgnoreCase("y") || cmd.equals("确认")
                    || cmd.equalsIgnoreCase("yes")) {
                String pendingGroup = pendingInstall.get();
                pendingInstall.set(null);
                if (pendingGroup == null || !pendingGroup.equals(ctx.groupId)) {
                    reply.accept(Lang.t("mcdr.install.no_pending"));
                    return true;
                }
                reply.accept(installBridgePlugin());
                return true;
            }
            if (cmd.equalsIgnoreCase("install") || cmd.equals("安装")) {
                pendingInstall.set(ctx.groupId);
                reply.accept(Lang.t("mcdr.install.confirm"));
                return true;
            }'''
assert old in t, "install anchor"
t = t.replace(old, new, 1)

# 字段
old2 = '''    private final java.util.List<java.nio.file.Path> mcdrBridgeFiles ='''
if 'private final java.util.concurrent.atomic.AtomicReference<String> pendingInstall' not in t:
    add = '''    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */
    private final java.util.concurrent.atomic.AtomicReference<String> pendingInstall =
            new java.util.concurrent.atomic.AtomicReference<>();

''' + old2
    t = t.replace(old2, add, 1)
    print("  ok: pendingInstall field")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("code written")
