# -*- coding: utf-8 -*-
"""kele's Mod Updater —— 开服前把最新版 mod 换进 mods/。

设计要点（都是踩过的坑）：
1. **只在服务端启动前替换**（on_server_start_pre）：服务器运行时 mods/ 里的
   jar 是加载状态，替换会导致类加载混乱/下次启动崩溃。
2. 网络失败绝不阻塞开服：任何异常都只记日志，继续用现有 jar。
3. 保留旧版备份（mods/.backup/），出问题能一键回退。
4. 只认 NeoForge 1.21.1 的资产（文件名模式匹配），Fabric 版不会被误拉。
"""

import json
import threading
import os
import re
import shutil
import urllib.error
import urllib.request

from mcdreforged.api.all import *

# --------------------------------------------------------------------------- #
# 默认配置
# --------------------------------------------------------------------------- #
DEFAULT_CONFIG = {
    "repo": "szkele1145/kele-serverlink",
    "minecraft_version": "1.21.1",
    "prefer_web": True,
    "asset_pattern": r"keleserverlink-.*-neoforge-.*\.jar",
    "mods_dir": "mods",
    "auto_update_on_start": True,
    "include_prerelease": False,
    "keep_backup": True,
    "github_token": "",
    "timeout_seconds": 30,
    # mod 端 #mcdr 转发：允许执行的 MCDR 命令前缀；空列表 = 不限制
    "mcdr_command_allow": [],
    # 按日期判断更新（推荐）：远端资产 Last-Modified vs 本地 jar 修改时间。
    # 版本号可能被重复使用（都叫 v1.0.0），日期不会。
    "compare_by_date": True,
}


def _config_path(server: PluginServerInterface):
    # 注意：MCDR 2.x 的 get_data_folder() 返回的是 str（不是 pathlib.Path），
    # 直接 .joinpath() 会 AttributeError（真机验证抓到）。
    from pathlib import Path
    return Path(server.get_data_folder()) / "config.json"


def load_config(server: PluginServerInterface) -> dict:
    path = _config_path(server)
    cfg = dict(DEFAULT_CONFIG)
    try:
        if path.is_file():
            with open(path, "r", encoding="utf-8") as f:
                cfg.update(json.load(f))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                json.dump(DEFAULT_CONFIG, f, ensure_ascii=False, indent=2)
    except Exception as e:
        server.logger.warning(f"[Updater] 读取配置失败，使用默认值: {e}")
    return cfg


# --------------------------------------------------------------------------- #
# GitHub API
# --------------------------------------------------------------------------- #
def _headers(cfg: dict) -> dict:
    h = {"User-Agent": "kele-mod-updater", "Accept": "application/vnd.github+json"}
    token = (cfg.get("github_token") or "").strip()
    if token:
        h["Authorization"] = "token " + token
    return h


def fetch_latest_tag_via_web(cfg: dict):
    """通过网页重定向取最新 tag。

    github.com/{repo}/releases/latest 会 302 到 .../releases/tag/vX.Y.Z，
    跟随重定向后读最终 URL 即可 —— **不消耗 GitHub API 额度、不需要 token**。
    用户实测 API 经常 403（匿名 60 次/小时），这条路径基本不会失败。
    """
    url = f"https://github.com/{cfg['repo']}/releases/latest"
    req = urllib.request.Request(url, headers={"User-Agent": "kele-mod-updater"})
    with urllib.request.urlopen(req, timeout=cfg["timeout_seconds"]) as r:
        final = r.geturl()
    m = re.search(r"/tag/([^/?#]+)", final or "")
    if not m:
        return None
    return m.group(1).strip()


def asset_from_tag(cfg: dict, tag: str):
    """按文件名规则从 tag 拼出资产（网页方式拿不到 assets 列表时用）。

    规则：keleserverlink-<mc版本>-neoforge-<版本>.jar，版本 = tag 去掉 v。
    """
    version = tag[1:] if tag[:1] in ("v", "V") else tag
    mc = cfg.get("minecraft_version", "1.21.1")
    name = f"keleserverlink-{mc}-neoforge-{version}.jar"
    url = f"https://github.com/{cfg['repo']}/releases/download/{tag}/{name}"
    return {"name": name, "browser_download_url": url, "tag_name": tag}


def fetch_release(cfg: dict) -> dict:
    """取最新的 Release（或预发布）。网络/JSON 异常向上抛，由调用方兜底。

    优先网页重定向（无 API 限流）；失败再退 GitHub API（可配 token/镜像）。
    """
    repo = cfg["repo"]
    # 预发布只能走 API（网页 latest 只给正式版）
    if cfg.get("prefer_web", True) and not cfg.get("include_prerelease"):
        try:
            tag = fetch_latest_tag_via_web(cfg)
            if tag:
                return asset_from_tag(cfg, tag)
        except Exception as e:
            # 网页方式失败不致命，继续走 API
            print(f"[Updater] web latest failed: {e!r}")
    if cfg.get("include_prerelease"):
        url = f"https://api.github.com/repos/{repo}/releases?per_page=1"
        req = urllib.request.Request(url, headers=_headers(cfg))
        with urllib.request.urlopen(req, timeout=cfg["timeout_seconds"]) as r:
            data = json.loads(r.read().decode("utf-8"))
        if not data:
            raise RuntimeError("仓库还没有任何 Release")
        return data[0]
    url = f"https://api.github.com/repos/{repo}/releases/latest"
    req = urllib.request.Request(url, headers=_headers(cfg))
    with urllib.request.urlopen(req, timeout=cfg["timeout_seconds"]) as r:
        return json.loads(r.read().decode("utf-8"))


def pick_asset(release: dict, pattern: str):
    """从 assets 里挑出符合模式、且不是 sources/javadoc 的 jar。

    网页重定向模式没有 assets 数组 —— 那种情况下 fetch_release 已经按
    文件名规则拼好了 name/browser_download_url，这里直接校验模式即可。
    """
    if not release.get("assets") and release.get("browser_download_url"):
        name = release.get("name", "")
        if name.endswith(".jar") and re.search(pattern, name):
            return release
        return None
    rx = re.compile(pattern)
    for a in release.get("assets", []):
        name = a.get("name", "")
        if not name.endswith(".jar"):
            continue
        if "sources" in name or "javadoc" in name:
            continue
        if rx.search(name):
            return a
    return None


def download(server: PluginServerInterface, cfg: dict, url: str, dest: str):
    """下载到临时文件，成功后再原子替换。"""
    tmp = dest + ".part"
    req = urllib.request.Request(url, headers={"User-Agent": "kele-mod-updater"})
    with urllib.request.urlopen(req, timeout=cfg["timeout_seconds"]) as r, \
            open(tmp, "wb") as f:
        shutil.copyfileobj(r, f)
    size = os.path.getsize(tmp)
    if size < 1024:
        os.remove(tmp)
        raise RuntimeError(f"下载文件过小（{size} 字节），可能不是 jar")
    os.replace(tmp, dest)
    server.logger.info(f"[Updater] 已下载 {os.path.basename(dest)}（{size} 字节）")


# --------------------------------------------------------------------------- #
# 安装
# --------------------------------------------------------------------------- #
def _server_dir(server: PluginServerInterface) -> str:
    """MCDR 的服务端工作目录（兼容 str / Path 与缺键）。"""
    try:
        wd = server.get_mcdr_config().get("working_directory", ".")
    except Exception:
        wd = "."
    return str(wd)


def _mods_dir(server: PluginServerInterface, mods_dir: str) -> str:
    return os.path.join(_server_dir(server), mods_dir)


def installed_jars(mods_dir: str, pattern: str):
    if not os.path.isdir(mods_dir):
        return []
    rx = re.compile(pattern)
    return [os.path.join(mods_dir, n) for n in os.listdir(mods_dir)
            if n.endswith(".jar") and rx.search(n) and "sources" not in n]


def remote_info(url: str, timeout: int):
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


def local_jar_size(mods_dir: str, pattern: str) -> int:
    """mods 里匹配 jar 的大小（多个取最大的那个）；没有返回 0。"""
    jars = installed_jars(mods_dir, pattern)
    if not jars:
        return 0
    try:
        return max(os.path.getsize(p) for p in jars)
    except Exception:
        return 0


def remote_last_modified(url: str, timeout: int) -> float:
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


def install(server: PluginServerInterface, cfg: dict, asset: dict, mods_dir: str) -> str:
    """把资产装进 mods/；返回安装后的文件名。"""
    name = asset["name"]
    target = os.path.join(mods_dir, name)

    existing = installed_jars(mods_dir, cfg["asset_pattern"])
    if any(os.path.basename(p) == name for p in existing):
        return name  # 已是同版本

    os.makedirs(mods_dir, exist_ok=True)

    # 先下载到 mods 目录下的临时名，成功后再替换
    download(server, cfg, asset["browser_download_url"], target + ".download")
    os.replace(target + ".download", target)

    # 备份/清理旧版
    if cfg.get("keep_backup") and existing:
        backup_dir = os.path.join(mods_dir, ".backup")
        os.makedirs(backup_dir, exist_ok=True)
        for old in existing:
            if os.path.basename(old) == name:
                continue
            try:
                shutil.move(old, os.path.join(backup_dir, os.path.basename(old)))
                server.logger.info(f"[Updater] 旧版已备份: {os.path.basename(old)}")
            except Exception as e:
                server.logger.warning(f"[Updater] 备份旧版失败: {e}")
    else:
        for old in existing:
            if os.path.basename(old) != name:
                try:
                    os.remove(old)
                    server.logger.info(f"[Updater] 已删除旧版: {os.path.basename(old)}")
                except Exception as e:
                    server.logger.warning(f"[Updater] 删除旧版失败: {e}")

    return name


def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool,
                     notify_group=None) -> None:
    """检查并（可选）安装更新。所有异常都在这里兜住，绝不影响开服。"""
    mods_dir = _mods_dir(server, cfg["mods_dir"])
    try:
        release = fetch_release(cfg)
        tag = release.get("tag_name", "?")
        asset = pick_asset(release, cfg["asset_pattern"])
        if asset is None:
            server.logger.warning(
                f"[Updater] Release {tag} 里没有匹配 {cfg['asset_pattern']} 的组件")
            return

        name = asset["name"]
        existing = installed_jars(mods_dir, cfg["asset_pattern"])
        already = any(os.path.basename(p) == name for p in existing)

        # **按日期判断**（默认）：远端上传时间 vs 本地 jar 修改时间。
        # 版本号可能重复使用（都叫 v1.0.0），日期才是真相。
        if cfg.get("compare_by_date", True):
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
                    if notify_group:
                        push_reply(server, notify_group,
                                   f"已是最新（内容一致 {local_size} 字节），无需更新")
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

        server.logger.info(f"[Updater] 发现新版本 {tag} → {name}")
        if notify_group:
            push_reply(server, notify_group, f"发现新版本 {tag} → {name}，开始下载…")
        if not auto:
            return
        installed = install(server, cfg, asset, mods_dir)
        server.logger.info(f"[Updater] 安装完成: {installed}")
        if notify_group:
            push_reply(server, notify_group, f"已安装 {installed}\n重启服务器后生效")
    except urllib.error.HTTPError as e:
        server.logger.warning(
            f"[Updater] 检查失败: HTTP {e.code}"
            + ("（API 限流：可填 github_token，或检查网络能否访问 github.com）"
               if e.code in (403, 429) else ""))
    except Exception as e:
        server.logger.warning(f"[Updater] 检查更新失败（不影响开服）: {e}")
        if notify_group:
            push_reply(server, notify_group, f"更新失败: {e}")


# --------------------------------------------------------------------------- #
# mod → MCDR 命令转发 + 结果回传 QQ 群
# --------------------------------------------------------------------------- #
_MARKER = re.compile(r"\[KELE_MCDR\]\s*(.+)")

_pending_group = threading.local()


def _reply_file(server):
    """mod ↔ 插件的回传文件（mod 的 config 目录下）。"""
    try:
        base = Path(server.get_data_folder()).parent.parent
        return base / "config" / "keleserverlink" / "mcdr_reply.json"
    except Exception:
        return None


def push_reply(server, group, text):
    """插件 → mod：把一条要发到 QQ 群的结果追加进回传文件。"""
    f = _reply_file(server)
    if f is None or not group:
        return
    try:
        data = {}
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
        arr = data.get("replies") or []
        arr.append({"group": group, "text": text})
        data["replies"] = arr
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception as e:
        try:
            server.logger.warning(f"[Updater] 写回传文件失败: {e}")
        except Exception:
            pass


def read_pending(server):
    """mod → 插件：读取待执行请求（群号 + 命令）。"""
    f = _reply_file(server)
    if f is None or not f.exists():
        return None
    try:
        data = json.loads(f.read_text(encoding="utf-8"))
        p = data.get("pending")
        return p if isinstance(p, dict) and p.get("cmd") else None
    except Exception:
        return None


def pop_pending(server):
    """插件读完 pending 后清掉（避免重复执行）。"""
    f = _reply_file(server)
    if f is None or not f.exists():
        return
    try:
        data = json.loads(f.read_text(encoding="utf-8"))
        data["pending"] = None
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception:
        pass


def _reply_file(server: PluginServerInterface):
    """mod ↔ 插件的回传文件（放在 mod 的 config 目录下）。"""
    base = Path(server.get_data_folder()).parent.parent
    return base / "config" / "keleserverlink" / "mcdr_reply.json"


def push_reply(server: PluginServerInterface, group: str, text: str):
    """插件 → mod：把一条要发到 QQ 群的结果追加进回传文件。"""
    f = _reply_file(server)
    data = {}
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
    except Exception:
        data = {}
    arr = data.get("replies") or []
    arr.append({"group": group, "text": text})
    data["replies"] = arr
    try:
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception as e:
        server.logger.warning(f"[Updater] 写回传文件失败: {e}")


def read_pending(server: PluginServerInterface):
    """mod → 插件：读取待执行的请求（群号 + 命令）。"""
    f = _reply_file(server)
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
            return data.get("pending") or None
    except Exception:
        pass
    return None


def pop_pending(server: PluginServerInterface):
    """插件读完 pending 后清掉（避免重复执行）。"""
    f = _reply_file(server)
    try:
        if f.exists():
            data = json.loads(f.read_text(encoding="utf-8"))
            data["pending"] = None
            f.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    except Exception:
        pass


def on_info(server: PluginServerInterface, info):
    """监听服务器输出里的 [KELE_MCDR] 标记，把内容交给 MCDR 执行。

    链路：mod 收到 #mcdr <命令> 后把它写进服务器控制台输出（带标记），
    这里捕获标记后用 server.execute() 送回 MCDR 的命令解析器 ——
    于是 !!MCDR reload / !!qb make 这类 MCDR 命令就能从 QQ 触发。
    """
    if info is None or getattr(info, "is_user", False):
        return
    m = _MARKER.search(info.content or "")
    if not m:
        return
    cmd = m.group(1).strip()
    if not cmd:
        return
    # mod 把发起群号写在 pending 里 —— 执行结果要发回那个群
    pending = read_pending(server)
    if pending and pending.get("cmd") == cmd:
        _pending_group.group = pending.get("group")
        pop_pending(server)
    else:
        _pending_group.group = None
    cfg = load_config(server)
    allow = cfg.get("mcdr_command_allow") or []
    if allow and not any(cmd.startswith(prefix) for prefix in allow):
        server.logger.warning(f"[Updater] 拒绝执行未在白名单的 MCDR 命令: {cmd}")
        return
    server.logger.info(f"[Updater] 转发给 MCDR 执行: {cmd}")
    try:
        server.execute(cmd)
    except Exception as e:
        server.logger.warning(f"[Updater] 执行失败: {e}")


# --------------------------------------------------------------------------- #
# MCDR 入口
# --------------------------------------------------------------------------- #
def on_load(server: PluginServerInterface, prev_module):
    cfg = load_config(server)
    server.logger.info(f"[Updater] 已加载，仓库={cfg['repo']}，自动更新={cfg['auto_update_on_start']}")

    def show_help(src):
        src.reply(
            "§6kele's Mod Updater§r\n"
            "§7!!klsl check§r  检查最新版本\n"
            "§7!!klsl update§r 立即下载并安装（需重启服务器生效）\n"
            "§7!!klsl status§r 当前安装与配置状态"
        )

    def do_status(src):
        cfg2 = load_config(server)
        mods_dir = _mods_dir(server, cfg2["mods_dir"])
        jars = installed_jars(mods_dir, cfg2["asset_pattern"])
        lines = [f"§7仓库：§f{cfg2['repo']}",
                 f"§7mods 目录：§f{mods_dir}",
                 f"§7自动更新：§f{'开' if cfg2['auto_update_on_start'] else '关'}"]
        if jars:
            for j in jars:
                lines.append(f"§7已安装：§f{os.path.basename(j)}")
        else:
            lines.append("§7已安装：§c无")
        src.reply("\n".join(lines))

    def cmd_check(src):
        g = getattr(_pending_group, "group", None)
        check_and_update(server, load_config(server), auto=False, notify_group=g)
        src.reply("§a检查完成（详见控制台日志）")
        if g:
            push_reply(server, g, "检查完成（详见控制台日志）")

    def cmd_update(src):
        g = getattr(_pending_group, "group", None)
        if g:
            push_reply(server, g, "开始下载最新版本…")
        src.reply("§e开始下载最新版本…")
        check_and_update(server, load_config(server), auto=True, notify_group=g)
        src.reply("§a完成，§l重启服务器§r§a后生效")
        if g:
            push_reply(server, g, "完成，重启服务器后生效")

    root = Literal("!!klsl").runs(show_help)
    root.then(Literal("check").runs(cmd_check))
    root.then(Literal("update").runs(cmd_update))
    root.then(Literal("status").runs(do_status))
    server.register_command(root)


def on_server_start_pre(server: PluginServerInterface):
    """服务端启动**前**检查并替换 —— 此刻 mods/ 还没被加载，替换安全。"""
    cfg = load_config(server)
    if not cfg.get("auto_update_on_start"):
        return
    check_and_update(server, cfg, auto=True)
