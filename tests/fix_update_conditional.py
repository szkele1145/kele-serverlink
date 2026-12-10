# -*- coding: utf-8 -*-
"""只在「发现更新」时追加插件引导（已是最新就不打扰）。

用文案 key 判断：UpdateChecker 的「已是最新」消息以这些 key 开头。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''                msg += bridgeReady()
                        ? Lang.t("update.bridge.ok")
                        : Lang.t("update.bridge.off");
                reply.accept(msg);'''
new = '''                // 只在「发现更新」时追加引导；「已是最新」不打扰
                boolean isLatest = msg.startsWith(Lang.t("k.ed01ab702d"))
                        || msg.startsWith(Lang.t("k.d5880941dc"))
                        || msg.startsWith(Lang.t("k.715933b905"));
                if (!isLatest) {
                    msg += bridgeReady()
                            ? Lang.t("update.bridge.ok")
                            : Lang.t("update.bridge.off");
                }
                reply.accept(msg);'''
assert old in t, "anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
