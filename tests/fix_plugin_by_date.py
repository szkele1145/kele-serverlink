# -*- coding: utf-8 -*-
"""MCDR 插件：按日期判断是否需要更新。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) 配置项
old = '''    "mcdr_command_allow": [],
}'''
new = '''    "mcdr_command_allow": [],
    # 按日期判断更新（推荐）：远端资产 Last-Modified vs 本地 jar 修改时间。
    # 版本号可能被重复使用（都叫 v1.0.0），日期不会。
    "compare_by_date": True,
}'''
if old in t:
    t = t.replace(old, new, 1)
    print("ok: config")
else:
    print("!! MISS: config")

# 2) 辅助函数（放在 installed_jars 之后）
anchor = '''def install(server: PluginServerInterface, cfg: dict, asset: dict, mods_dir: str) -> str:'''
helper = '''def remote_last_modified(url: str, timeout: int) -> float:
    """远端资产的 Last-Modified（Unix 时间戳）；取不到返回 0。

    GitHub Release 资产是 302 到 objects/release-assets 域名，urllib 默认
    跟随重定向，HEAD 请求能拿到最终响应的 Last-Modified —— 这就是「这个文件
    是什么时候上传的」，与版本号无关。
    """
    try:
        req = urllib.request.Request(
            url, method="HEAD", headers={"User-Agent": "kele-mod-updater"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            lm = r.headers.get("Last-Modified")
        if not lm:
            return 0.0
        import email.utils
        return email.utils.parsedate_to_datetime(lm).timestamp()
    except Exception as e:
        print(f"[Updater] 取 Last-Modified 失败: {e!r}")
        return 0.0


def newest_local_jar_time(mods_dir: str, pattern: str) -> float:
    """mods 目录里符合模式的 jar 的最新修改时间；没有则 0。"""
    jars = installed_jars(mods_dir, pattern)
    if not jars:
        return 0.0
    return max(os.path.getmtime(p) for p in jars)


def fmt_ts(ts: float) -> str:
    try:
        import datetime
        return datetime.datetime.fromtimestamp(ts).strftime("%Y-%m-%d %H:%M")
    except Exception:
        return str(ts)


def install(server: PluginServerInterface, cfg: dict, asset: dict, mods_dir: str) -> str:'''
if anchor in t:
    t = t.replace(anchor, helper, 1)
    print("ok: helpers")
else:
    print("!! MISS: helpers anchor")

# 3) check_and_update：日期优先
old_block = '''        name = asset["name"]
        existing = installed_jars(mods_dir, cfg["asset_pattern"])
        already = any(os.path.basename(p) == name for p in existing)
        if already:
            server.logger.info(f"[Updater] 已是最新（{name}, {tag}）")
            return

        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")'''
new_block = '''        name = asset["name"]
        existing = installed_jars(mods_dir, cfg["asset_pattern"])
        already = any(os.path.basename(p) == name for p in existing)

        # **按日期判断**（默认）：远端上传时间 vs 本地 jar 修改时间。
        # 版本号可能重复使用（都叫 v1.0.0），日期才是真相。
        if cfg.get("compare_by_date", True):
            remote_ts = remote_last_modified(
                asset.get("browser_download_url", ""), cfg["timeout_seconds"])
            local_ts = newest_local_jar_time(mods_dir, cfg["asset_pattern"])
            if remote_ts > 0 and local_ts > 0:
                if remote_ts <= local_ts + 60:   # 60s 容差（打包与上传有先后）
                    server.logger.info(
                        f"[Updater] 已是最新（本地 {fmt_ts(local_ts)}，远端 {fmt_ts(remote_ts)}）")
                    return
                server.logger.info(
                    f"[Updater] 远端更新：{fmt_ts(local_ts)} → {fmt_ts(remote_ts)}（{tag}）")
            elif remote_ts > 0 and local_ts <= 0:
                server.logger.info(f"[Updater] mods 里没有匹配的 jar，开始下载 {name}")
            else:
                # 取不到远端时间 → 回退文件名比较
                if already:
                    server.logger.info(f"[Updater] 已是最新（{name}, {tag}，无法按日期比较）")
                    return
        elif already:
            server.logger.info(f"[Updater] 已是最新（{name}, {tag}）")
            return

        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")'''
if old_block in t:
    t = t.replace(old_block, new_block, 1)
    print("ok: check_and_update date logic")
else:
    print("!! MISS: check_and_update block")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
