# -*- coding: utf-8 -*-
"""去掉 #mcdr install 拦截（让 MCDR 命令正常执行）。

用户要 #mcdr <任意命令> 都转发（包括 install），插件安装改用独立命令
#安装插件（带二次确认）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 删掉 install 拦截块（从注释到 y 分支结束）
import re
pat = re.compile(r'        // install 相关命令\*\*无论桥接是否连通都要拦截.*?\n        if \(!bridgeReady\(\)\) \{\n            reply\.accept\(Lang\.t\("mcdr\.bridge\.offline"\)\);\n            return true;\n        \}\n', re.S)
m = pat.search(t)
if m:
    t = t[:m.start()] + '''        if (!bridgeReady()) {
            reply.accept(Lang.t("mcdr.bridge.offline"));
            return true;
        }
''' + t[m.end():]
    print("  ok: install intercept removed")
else:
    print("  MISS install block")

# 加 #安装插件 独立命令（在 #告警 拦截附近）
anchor = '''        // ---- 卡顿告警阈值（#告警 阈值 <tps> <mspt>）----'''
add = '''        // ---- 安装/重装桥接插件（#安装插件，带二次确认）----
        if ("安装插件".equals(sub) || "installplugin".equals(sub)) {
            if (!ctx.isAdmin) {
                reply.accept(Lang.t("k.0a218a2ed6"));
                return true;
            }
            String a = args == null ? "" : args.trim();
            if (a.equalsIgnoreCase("y") || a.equals("确认")) {
                String pending = pendingInstall.get();
                pendingInstall.set(null);
                if (pending == null || !pending.equals(ctx.groupId)) {
                    reply.accept(Lang.t("mcdr.install.no_pending"));
                    return true;
                }
                reply.accept(installBridgePlugin());
                return true;
            }
            pendingInstall.set(ctx.groupId);
            reply.accept("[MCDR] 将安装/覆盖桥接插件到 MCDR 的 plugins/。\\n确认请回复：#安装插件 y");
            return true;
        }

''' + anchor
if anchor in t and "安装插件" not in t:
    t = t.replace(anchor, add, 1)
    print("  ok: #安装插件 command")
else:
    print("  skip #安装插件 (exists or anchor miss)")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
