# -*- coding: utf-8 -*-
"""把 #mcdr 安装引导做明白（中英双语，走语言包）。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
L = BASE + r"\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))

zh["mcdr.bridge.offline"] = (
    "[MCDR] 桥接插件未连通，命令无法执行。\n"
    "我需要把内置插件装进 MCDR 的 plugins/ 目录（服务器目录的上一级）才能工作。\n"
    "不占用端口、不改你的配置。\n"
    "确认安装请回复：#mcdr install\n"
    "装好后需要重启 MCDR（见下一步提示）。")
en["mcdr.bridge.offline"] = (
    "[MCDR] Bridge plugin offline — command not executed.\n"
    "I need to install the bundled plugin into MCDR's plugins/ "
    "(the parent of the server directory).\n"
    "No ports, no config changes.\n"
    "Reply #mcdr install to confirm.\n"
    "You'll need to restart MCDR afterwards (see next step).")

zh["mcdr.bridge.installed"] = (
    "[MCDR] ✅ 插件已安装到：\n{0}\n\n"
    "【下一步】重启 MCDR：\n"
    "1. 在面板点「重启实例」（会同时重启 MCDR 和服务器），\n"
    "   或在 MCDR 控制台输入 !!MCDR restart；\n"
    "2. 等服务器重新开好后，发 #mcdr !!qb list 验证；\n"
    "3. 看到 [MCDR] 开头的回复就成功了，之后无人在线也能回档。\n"
    "注意：必须重启 MCDR（不是只重启服务器），插件才会加载。")
en["mcdr.bridge.installed"] = (
    "[MCDR] ✅ Plugin installed to:\n{0}\n\n"
    "【NEXT STEP】Restart MCDR:\n"
    "1. Click 'Restart instance' in your panel (restarts MCDR + server), "
    "or type !!MCDR restart in the MCDR console;\n"
    "2. After the server is back, send #mcdr !!qb list to verify;\n"
    "3. A reply starting with [MCDR] means success — rollback works "
    "even with no players online.\n"
    "Note: you must restart MCDR (not just the server) for the plugin to load.")

zh["mcdr.bridge.exists"] = (
    "[MCDR] 插件已存在：{0}\n"
    "如果它是旧版（不带桥接），请手动删除该文件后重启 MCDR，"
    "再发 #mcdr install 重新安装。")
en["mcdr.bridge.exists"] = (
    "[MCDR] Plugin already exists: {0}\n"
    "If it's an old version (no bridge), delete that file manually, "
    "restart MCDR, then send #mcdr install again.")

for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang keys added")

# 代码：替换硬编码提示
P = BASE + r"\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

old1 = '''            reply.accept("[MCDR] 桥接插件未连通，当前命令无法执行。\\n"
                    + "我可以自动把内置插件装进 MCDR 的 plugins/ 目录（服务器目录的上一级），\\n"
                    + "不占用端口。确认安装请回复：#mcdr install\\n"
                    + "（装好后需重启 MCDR 才会生效）");'''
new1 = '''            reply.accept(Lang.t("mcdr.bridge.offline"));'''
if old1 in t:
    t = t.replace(old1, new1, 1)
    print("  ok: offline prompt")
else:
    print("  MISS offline prompt")

old2 = '''            return "[MCDR] 插件已存在：" + target.toAbsolutePath()
                    + "\\n如果是旧版，请手动删除后重启 MCDR 再执行 #mcdr install。";'''
new2 = '''            return Lang.t("mcdr.bridge.exists", target.toAbsolutePath());'''
if old2 in t:
    t = t.replace(old2, new2, 1)
    print("  ok: exists prompt")
else:
    print("  MISS exists prompt")

old3 = '''            return "[MCDR] 插件已安装到：\\n" + target.toAbsolutePath()
                    + "\\n请在面板重启 MCDR，然后重新发 #mcdr 命令。";'''
new3 = '''            return Lang.t("mcdr.bridge.installed", target.toAbsolutePath());'''
if old3 in t:
    t = t.replace(old3, new3, 1)
    print("  ok: installed prompt")
else:
    print("  MISS installed prompt")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
