# -*- coding: utf-8 -*-
"""MCDR 插件：改大小优先（时间仅兜底，容差 5 分钟）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) 新增 remote_info（时间 + 大小）
old_fn = '''def remote_last_modified(url: str, timeout: int) -> float:'''
new_fn = '''def remote_info(url: str, timeout: int):
    """远端资产的 (Last-Modified 时间戳, Content-Length)；取不到给 0。

    大小是判断「是否同一文件」的可靠依据：同一次构建产出的 jar，
    上传时间必然晚于构建时间，用时间差判断会把同一文件误看成更新。
    """
    try:
        req = urllib.request.Request(
            url, method="HEAD", headers={"User-Agent": "kele-mod-updater"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            lm = r.headers.get("Last-Modified")
            size = int(r.headers.get("Content-Length") or 0)
        ts = 0.0
        if lm:
            import email.utils
            ts = email.utils.parsedate_to_datetime(lm).timestamp()
        return ts, size
    except Exception as e:
        print(f"[Updater] 取远端信息失败: {e!r}")
        return 0.0, 0


def local_jar_size(mods_dir: str, pattern: str) -> int:
    """mods 里匹配 jar 的大小（多个取最大的那个）；没有返回 0。"""
    jars = installed_jars(mods_dir, pattern)
    if not jars:
        return 0
    try:
        return max(os.path.getsize(p) for p in jars)
    except Exception:
        return 0


def remote_last_modified(url: str, timeout: int) -> float:'''
if old_fn in t:
    t = t.replace(old_fn, new_fn, 1)
    print("ok: remote_info helper")
else:
    print("!! MISS: helper anchor")

# 2) 判断逻辑改大小优先
old_block = '''        if cfg.get("compare_by_date", True):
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
                    return'''
new_block = '''        if cfg.get("compare_by_date", True):
            remote_ts, remote_size = remote_info(
                asset.get("browser_download_url", ""), cfg["timeout_seconds"])
            local_ts = newest_local_jar_time(mods_dir, cfg["asset_pattern"])
            local_size = local_jar_size(mods_dir, cfg["asset_pattern"])

            # **大小优先**：大小一致基本就是同一个文件（同一次构建的产物，
            # 上传时间必然晚于构建时间 —— 用时间差判断会误报）。
            if remote_size > 0 and local_size > 0:
                if remote_size == local_size:
                    server.logger.info(
                        f"[Updater] 已是最新（大小一致 {local_size} 字节；"
                        f"远端 {fmt_ts(remote_ts) if remote_ts else '未知'} 上传）")
                    return
                server.logger.info(
                    f"[Updater] 发现更新：{local_size} → {remote_size} 字节（{tag}）")
            elif remote_size > 0 and local_size <= 0:
                server.logger.info(f"[Updater] mods 里没有匹配的 jar，开始下载 {name}")
            elif remote_ts > 0 and local_ts > 0:
                # 拿不到大小 → 退回时间比较，容差 5 分钟
                if remote_ts > local_ts + 300:
                    server.logger.info(
                        f"[Updater] 远端更新：{fmt_ts(local_ts)} → {fmt_ts(remote_ts)}（{tag}）")
                else:
                    server.logger.info(
                        f"[Updater] 已是最新（本地 {fmt_ts(local_ts)}，"
                        f"远端 {fmt_ts(remote_ts)}，5 分钟内视为同一文件）")
                    return
            else:
                # 什么都拿不到 → 回退文件名比较
                if already:
                    server.logger.info(f"[Updater] 已是最新（{name}, {tag}，无法比较）")
                    return'''
if old_block in t:
    t = t.replace(old_block, new_block, 1)
    print("ok: size-first logic")
else:
    print("!! MISS: logic anchor")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
