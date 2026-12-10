# -*- coding: utf-8 -*-
import io, json, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
L = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\resources\keleserverlink\lang"
zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))

zh["update.bridge.ok"] = (
    "\n【MCDR 一键更新】桥接插件已就绪：发 #mcdr !!klsl check 检查，"
    "#mcdr !!klsl update 自动下载安装，完成后重启服务器生效。")
en["update.bridge.ok"] = (
    "\n[MCDR one-click] Bridge plugin online: send #mcdr !!klsl check to check, "
    "#mcdr !!klsl update to auto-install, then restart the server.")

zh["update.bridge.off"] = (
    "\n【MCDR 更新（需先装插件）】\n"
    "1. 群内发 #mcdr install 自动安装桥接插件（或把 kele_mod_updater.mcdr "
    "放进 MCDR 的 plugins/）；\n"
    "2. 重启 MCDR 加载插件；\n"
    "3. 在 MCDR 控制台执行 !!klsl check 检查、!!klsl update 下载安装；\n"
    "4. 重启服务器生效。\n"
    "（无 MCDR 也可直接手动把新版 jar 放进 mods/ 后重启）")
en["update.bridge.off"] = (
    "\n[MCDR update (plugin required)]\n"
    "1. Send #mcdr install in the group for auto-install (or put "
    "kele_mod_updater.mcdr into MCDR's plugins/);\n"
    "2. Restart MCDR to load the plugin;\n"
    "3. Run !!klsl check / !!klsl update in the MCDR console;\n"
    "4. Restart the server to apply.\n"
    "(Without MCDR: just put the new jar into mods/ and restart.)")

for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang updated")
