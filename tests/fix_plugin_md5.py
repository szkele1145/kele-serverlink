# -*- coding: utf-8 -*-
"""MCDR 插件：改用 MD5 内容比较 + cache-busting。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) remote_info 加 MD5 + cache-busting
start = t.find("def remote_info(url: str, timeout: int):")
end = t.find("def local_jar_size(mods_dir: str, pattern: str) -> int:")
assert start > 0 and end > start, "remote_info anchor"

new_fn = '''def remote_info(url: str, timeout: int):
    """远端资产的 (Last-Modified 时间戳, Content-Length, 内容 MD5)。

    **必须加 cache-busting 参数**：GitHub 下载 URL 走 CDN，同名资产覆盖重传
    后 CDN 仍可能返回旧数据（实测 API 显示 247667，HEAD 却是缓存里的 245643）。
    加个时间戳 query 促使回源。

    MD5 来自 Azure Blob 的 x-ms-blob-content-md5（Base64），是文件内容的
    真实摘要 —— 用它判断「是不是同一个文件」，不受大小变化、上传时间、
    CDN 缓存影响。
    """
    try:
        import time
        bust = url + ("&" if "?" in url else "?") + f"t={int(time.time()*1000)}"
        req = urllib.request.Request(
            bust, method="HEAD", headers={"User-Agent": "kele-mod-updater"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            lm = r.headers.get("Last-Modified")
            size = int(r.headers.get("Content-Length") or 0)
            md5 = r.headers.get("x-ms-blob-content-md5")
        ts = 0.0
        if lm:
            import email.utils
            ts = email.utils.parsedate_to_datetime(lm).timestamp()
        return ts, size, (md5.strip() if md5 else None)
    except Exception as e:
        print(f"[Updater] 取远端信息失败: {e!r}")
        return 0.0, 0, None


def local_jar_md5(mods_dir: str, pattern: str):
    """mods 里匹配 jar 的 MD5（Base64）；没有返回 None。"""
    jars = installed_jars(mods_dir, pattern)
    if not jars:
        return None
    try:
        import hashlib, base64
        p = max(jars, key=os.path.getsize)
        with open(p, "rb") as f:
            return base64.b64encode(hashlib.md5(f.read()).digest()).decode()
    except Exception:
        return None


'''
t = t[:start] + new_fn + t[end:]

# 2) 判断逻辑改 MD5 优先
old_block_start = t.find('        if cfg.get("compare_by_date", True):')
old_block_end = t.find('        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")')
if old_block_start > 0 and old_block_end > old_block_start:
    new_block = '''        if cfg.get("compare_by_date", True):
            remote_ts, remote_size, remote_md5 = remote_info(
                asset.get("browser_download_url", ""), cfg["timeout_seconds"])
            local_md5 = local_jar_md5(mods_dir, cfg["asset_pattern"])
            local_ts = newest_local_jar_time(mods_dir, cfg["asset_pattern"])
            local_size = local_jar_size(mods_dir, cfg["asset_pattern"])

            # **MD5 优先**：唯一能准确回答「是不是同一个文件」的依据。
            # 大小会被回滚欺骗（变小也可能是退回旧版），时间又受上传延迟
            # 与 CDN 缓存影响。
            if local_md5 and remote_md5:
                if local_md5 == remote_md5:
                    server.logger.info(
                        f"[Updater] 已是最新（内容一致 {local_size} 字节；"
                        f"远端 {fmt_ts(remote_ts) if remote_ts else '未知'} 上传）")
                    return
                server.logger.info(
                    f"[Updater] 发现更新（内容不同 {local_size} → {remote_size} 字节，{tag}）")
            elif local_size > 0 and remote_size > 0:
                # 没 MD5 → 退回大小
                if local_size == remote_size:
                    server.logger.info(
                        f"[Updater] 已是最新（大小一致 {local_size} 字节，无法比对内容）")
                    return
                server.logger.info(
                    f"[Updater] 发现更新：{local_size} → {remote_size} 字节（{tag}）")
            elif remote_size > 0 and local_size <= 0:
                server.logger.info(f"[Updater] mods 里没有匹配的 jar，开始下载 {name}")
            elif remote_ts > 0 and local_ts > 0:
                # 再退回时间，容差 5 分钟
                if remote_ts > local_ts + 300:
                    server.logger.info(
                        f"[Updater] 远端更新：{fmt_ts(local_ts)} → {fmt_ts(remote_ts)}（{tag}）")
                else:
                    server.logger.info(
                        f"[Updater] 已是最新（本地 {fmt_ts(local_ts)}，"
                        f"远端 {fmt_ts(remote_ts)}，5 分钟内视为同一文件）")
                    return
            elif already:
                server.logger.info(f"[Updater] 已是最新（{name}, {tag}，无法比较）")
                return

'''
    t = t[:old_block_start] + new_block + t[old_block_end:]
    print("ok: md5-first logic")
else:
    print("!! MISS: logic block")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
