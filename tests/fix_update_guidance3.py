# -*- coding: utf-8 -*-
"""#检查更新：不再改 Result，直接用插件的 !!klsl check/update 逻辑。

- mod 自带检查照常显示（原本的 message()）
- 末尾追加引导：桥接连通 → 提示 #mcdr !!klsl check / update；
  不连通 → 提示装插件 + 在 MCDR 控制台执行 !!klsl check/update
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

start = t.find('            case "检查更新":')
assert start > 0, "anchor"
end = t.find('            case "投票":', start)
assert end > start, "end anchor"

new = '''            case "检查更新":
            case "update": {
                // mod 自带检查（按日期/MD5，见 UpdateChecker）
                String msg = new com.kele.serverlink.system.UpdateChecker()
                        .checkByDate(config).message();
                // 追加 MCDR 插件引导（插件有完整的检查更新逻辑）：
                // 桥接连通 → 群里一键执行；不连通 → 给 MCDR 手动步骤
                msg += bridgeReady()
                        ? Lang.t("update.bridge.ok")
                        : Lang.t("update.bridge.off");
                reply.accept(msg);
                return true;
            }
'''
t = t[:start] + new + t[end:]

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
