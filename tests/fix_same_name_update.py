# -*- coding: utf-8 -*-
"""修 install()：同名文件不再直接跳过，按 MD5 判断是否真的一样。

覆盖发布时版本号不变（1.0.3），文件名永远相同 —— 旧逻辑
「同名 = 已是同版本」导致新版永远不会被下载安装。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''    existing = installed_jars(mods_dir, cfg["asset_pattern"])
    if any(os.path.basename(p) == name for p in existing):
        return name  # 已是同版本

    os.makedirs(mods_dir, exist_ok=True)'''
new = '''    existing = installed_jars(mods_dir, cfg["asset_pattern"])
    same_name = next((p for p in existing if os.path.basename(p) == name), None)
    if same_name:
        # **同名 ≠ 同内容**：覆盖发布时版本号不变（如 v1.0.3），
        # 文件名永远一样。必须按 MD5 判断内容是否真的相同，否则
        # 修复版永远不会被下载安装（真机：本地 09:57 构建，远端 10:45 更新，
        # 插件却一直说"已是同版本"）。
        local_md5 = local_jar_md5(mods_dir, cfg["asset_pattern"])
        remote_md5 = remote_info(
            asset.get("browser_download_url", ""), cfg["timeout_seconds"])[2]
        if local_md5 and remote_md5 and local_md5 == remote_md5:
            return name  # 内容真的一样，跳过
        server.logger.info(f"[Updater] 同名但内容不同，重新安装 {name}")

    os.makedirs(mods_dir, exist_ok=True)'''
assert old in t, "install anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
