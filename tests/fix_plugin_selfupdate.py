# -*- coding: utf-8 -*-
"""!!klsl update 同时更新插件本身。

Release 里有 kele_mod_updater.mcdr 资产；check_and_update 装 mod jar 后，
再检查并下载插件（写到 MCDR 的 plugins/），提示重启 MCDR。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

# 找 check_and_update 里 install 后的位置
old = '''        installed = install(server, cfg, asset, mods_dir)
        server.logger.info(f"[Updater] 安装完成: {installed}")'''
new = '''        installed = install(server, cfg, asset, mods_dir)
        server.logger.info(f"[Updater] 安装完成: {installed}")
        # **同时更新插件自身**：Release 里带 kele_mod_updater.mcdr，
        # 每次发版插件也在变（桥接/回显修复），不能只更新 mod jar。
        try:
            _self_update_plugin(server, release)
        except Exception as e:
            server.logger.warning(f"[Updater] 插件自更新失败（不影响 mod）: {e}")'''
assert old in t, "install anchor"
t = t.replace(old, new, 1)
print("  ok: call self update")

# 加 _self_update_plugin 函数（放 check_and_update 前）
anchor = '''def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool) -> None:'''
func = '''def _self_update_plugin(server, release):
    """下载 Release 里的 kele_mod_updater.mcdr 覆盖自身（需重启 MCDR 生效）。"""
    assets = release.get("assets") or []
    pa = next((a for a in assets if a.get("name") == "kele_mod_updater.mcdr"), None)
    if not pa:
        server.logger.info("[Updater] Release 无插件资产，跳过插件自更新")
        return
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    plugins = os.path.join(root, "plugins")
    target = os.path.join(plugins, "kele_mod_updater.mcdr")
    # 下载到临时文件再替换
    tmp = target + ".new"
    req = urllib.request.Request(pa["browser_download_url"],
                                 headers={"User-Agent": "kele-mod-updater"})
    with urllib.request.urlopen(req, timeout=15) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f)
    if os.path.getsize(tmp) < 1024:
        os.remove(tmp)
        return
    os.replace(tmp, target)
    server.logger.info("[Updater] 插件已更新，重启 MCDR 后生效")


''' + anchor
assert anchor in t, "func anchor"
t = t.replace(anchor, func, 1)
print("  ok: self update func")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
