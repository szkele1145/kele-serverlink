# -*- coding: utf-8 -*-
"""#检查更新：有更新时按桥接连通性给不同安装引导。"""
import io
import json
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"
L = BASE + r"\mod\src\main\resources\keleserverlink\lang"

zh = json.load(io.open(L + r"\zh_cn.json", encoding="utf-8"))
en = json.load(io.open(L + r"\en_us.json", encoding="utf-8"))

zh["update.bridge.ok"] = (
    "\n【一键安装】桥接插件已就绪，发 #mcdr !!klsl update 即可自动下载安装新模组，"
    "完成后重启服务器生效。")
en["update.bridge.ok"] = (
    "\n[One-click] Bridge plugin is online. Send #mcdr !!klsl update to download and "
    "install the new mod automatically, then restart the server.")

zh["update.bridge.off"] = (
    "\n【手动更新】如果你装了 MCDR：\n"
    "1. 先装桥接插件（群内发 #mcdr install 自动安装，或把 kele_mod_updater.mcdr "
    "放进 MCDR 的 plugins/ 目录）；\n"
    "2. 重启 MCDR 加载插件；\n"
    "3. 在 MCDR 控制台执行：!!klsl update（自动下载安装新模组）；\n"
    "4. 最后重启服务器即可生效。\n"
    "（也可以直接手动下载新版 jar 放进 mods/ 后重启服务器）")
en["update.bridge.off"] = (
    "\n[Manual] If you have MCDR:\n"
    "1. Install the bridge plugin (send #mcdr install in the group for auto-install, "
    "or put kele_mod_updater.mcdr into MCDR's plugins/);\n"
    "2. Restart MCDR to load the plugin;\n"
    "3. Run in the MCDR console: !!klsl update (downloads and installs the new mod);\n"
    "4. Restart the server to apply.\n"
    "(Or just download the new jar into mods/ and restart.)")

for name, d in (("zh_cn.json", zh), ("en_us.json", en)):
    io.open(L + "\\" + name, "w", encoding="utf-8", newline="\n").write(
        json.dumps(d, ensure_ascii=False, indent=2, sort_keys=True))
print("lang keys added")

# 命令层
P = BASE + r"\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
old = '''            case "检查更新":
            case "update":
                reply.accept(new com.kele.serverlink.system.UpdateChecker()
                    .checkByDate(config).message());
                return true;'''
new = '''            case "检查更新":
            case "update": {
                var ur = new com.kele.serverlink.system.UpdateChecker()
                        .checkByDate(config);
                String msg = ur.message();
                if (ur.hasUpdate()) {
                    // 有更新 → 按桥接插件连通性给不同引导
                    msg += bridgeReady()
                            ? Lang.t("update.bridge.ok")
                            : Lang.t("update.bridge.off");
                }
                reply.accept(msg);
                return true;
            }'''
if old in t:
    t = t.replace(old, new, 1)
    print("  ok: update command guidance")
else:
    print("  MISS update command")
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
