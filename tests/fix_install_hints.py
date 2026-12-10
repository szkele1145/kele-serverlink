# -*- coding: utf-8 -*-
"""把所有提示里的 #mcdr install / #mcdr y 改成 #安装插件 / #安装插件 y。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
L = BASE + r"\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))

updates = {
    "mcdr.install.confirm": (
        "[MCDR] 将把内置插件安装到 MCDR 的 plugins/（服务器目录上一级）。\n确认请回复：#安装插件 y\n取消请忽略。",
        "[MCDR] About to install the bundled plugin into MCDR's plugins/.\nReply #installplugin y to confirm, or ignore to cancel."),
    "mcdr.install.no_pending": (
        "[MCDR] 没有待确认的安装请求。请先发 #安装插件。",
        "[MCDR] No pending install. Send #installplugin first."),
    "mcdr.bridge.offline": (
        "[MCDR] 桥接插件未连通，命令无法执行。\n我需要把内置插件装进 MCDR 的 plugins/ 目录才能工作。\n不占用端口、不改配置。\n确认安装请回复：#安装插件\n装好后需重启 MCDR。",
        "[MCDR] Bridge plugin offline — command not executed.\nI need to install the bundled plugin into MCDR's plugins/.\nNo ports, no config changes.\nReply #installplugin to confirm, then restart MCDR."),
    "update.bridge.off": (
        "\n【MCDR 更新（需先装插件）】\n"
        "1. 群内发 #安装插件 自动安装桥接插件（或把 kele_mod_updater.mcdr 放进 MCDR 的 plugins/）；\n"
        "2. 重启 MCDR 加载插件；\n"
        "3. 在 MCDR 控制台执行 !!klsl check 检查、!!klsl update 下载安装；\n"
        "4. 重启服务器生效。\n"
        "（无 MCDR 也可直接手动把新版 jar 放进 mods/ 后重启）",
        "\n[MCDR update (plugin required)]\n"
        "1. Send #installplugin in the group for auto-install (or put kele_mod_updater.mcdr into MCDR's plugins/);\n"
        "2. Restart MCDR to load the plugin;\n"
        "3. Run !!klsl check / !!klsl update in the MCDR console;\n"
        "4. Restart the server to apply.\n"
        "(Without MCDR: just put the new jar into mods/ and restart.)"),
}
for k, (z, e) in updates.items():
    zh[k] = z
    en[k] = e
for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang updated")

# 代码里硬编码的提示
P = BASE + r"\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t
t = t.replace("确认请回复：#安装插件 y", "确认请回复：#安装插件 y")
t = t.replace("请先发 #mcdr install。", "请先发 #安装插件。")
t = t.replace("#mcdr install 自动安装桥接插件", "#安装插件 自动安装桥接插件")
t = t.replace("回复 #mcdr install 确认", "回复 #安装插件 确认")
if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("code updated")
