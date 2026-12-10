# -*- coding: utf-8 -*-
"""语言包：安装提示区分新装/覆盖，去掉「手动删除旧文件」。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))
zh["mcdr.bridge.installed"] = (
    "[MCDR] ✅ 插件已安装/覆盖到：\n{0}\n\n"
    "【下一步】重启 MCDR：\n"
    "1. 在面板点「重启实例」（会同时重启 MCDR 和服务器），\n"
    "   或在 MCDR 控制台输入 !!MCDR restart；\n"
    "2. 等服务器重新开好后，发 #mcdr !!qb list 验证；\n"
    "3. 看到 [MCDR] 开头的回复就成功了，之后无人在线也能回档。\n"
    "注意：必须重启 MCDR（不是只重启服务器），插件才会重新加载。")
en["mcdr.bridge.installed"] = (
    "[MCDR] ✅ Plugin installed/overwritten to:\n{0}\n\n"
    "【NEXT STEP】Restart MCDR:\n"
    "1. Click 'Restart instance' in your panel (restarts MCDR + server), "
    "or type !!MCDR restart in the MCDR console;\n"
    "2. After the server is back, send #mcdr !!qb list to verify;\n"
    "3. A reply starting with [MCDR] means success — rollback works "
    "even with no players online.\n"
    "Note: you must restart MCDR (not just the server) for the plugin to reload.")
for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang updated")
