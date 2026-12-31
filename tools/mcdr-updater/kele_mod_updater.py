# -*- coding: utf-8 -*-
"""kele's Mod Updater —— 开服前把最新版 mod 换进 mods/。

设计要点（都是踩过的坑）：
1. **只在服务端启动前替换**（on_server_start_pre）：服务器运行时 mods/ 里的
   jar 是加载状态，替换会导致类加载混乱/下次启动崩溃。
2. 网络失败绝不阻塞开服：任何异常都只记日志，继续用现有 jar。
3. 保留旧版备份（mods/.backup/），出问题能一键回退。
4. 同时匹配 MC 版本和加载器，不自动回退到旧版本。
"""

import json
import os
import re
import shutil
import tempfile
import zipfile
import threading
import time
import urllib.error
import urllib.request

from mcdreforged.api.all import *

# --------------------------------------------------------------------------- #
# 默认配置
# --------------------------------------------------------------------------- #
DEFAULT_CONFIG = {
    "repo": "szkele1145/kele-serverlink",
    # "auto" = 自动检测服务端 MC 版本与加载器（v1.1 新增，推荐）
    # 填具体值则强制使用，例如 "1.21.1" / "26.4"
    "minecraft_version": "auto",
    # "auto" = 自动检测（neoforge / forge / fabric）；其他值强制指定
    "loader": "auto",
    "prefer_web": True,
    # 自动检测时按「加载器」匹配资产；手动指定时用这个模式
    "asset_pattern": r"keleserverlink-.*-neoforge-.*\.jar",
    "mods_dir": "mods",
    "auto_update_on_start": True,
    "include_prerelease": False,
    "keep_backup": True,
    "github_token": "",
    "timeout_seconds": 8,
    # 网络不稳时自动重试（SSL EOF / 超时 / 5xx 常见于中间代理断连）
    "retry_times": 3,
    "retry_backoff": 1.6,
    # 可选代理，形如 http://127.0.0.1:7890；留空则直连
    "proxy": "",
    # 下载大文件的超时（秒）。与 timeout_seconds 分开：jar 有 2MB 左右，
    # 用 8 秒的短超时下载必然频繁 timed out。
    "download_timeout_seconds": 120,
    # 开服检查的总时限（秒）。MCDR 的 on_server_start_pre 在同步线程上跑，
    # 超过 10 秒会被 watchdog 判定为无响应。超时即跳过更新、用现有版本开服。
    "startup_budget_seconds": 8,
    # 下载镜像：按顺序尝试，先失败自动换下一个。留空则只用官方源。
    # 国内机房直连 GitHub 经常超时，镜像能显著提高成功率。
    "download_mirrors": [
        "https://gh-proxy.com/",
        "https://ghproxy.net/",
        "https://mirror.ghproxy.com/",
    ],
    # API 镜像（网页镜像代理不了 api.github.com，需要单独配）。
    "api_mirrors": [
        "https://gh-api.p3terx.com/",
        "https://api.github.moeyy.xyz/",
    ],
    # mod 端 #mcdr 转发：允许执行的 MCDR 命令前缀；空列表 = 不限制
    "mcdr_command_allow": [],
    # 按日期判断更新（推荐）：远端资产 Last-Modified vs 本地 jar 修改时间。
    # 版本号可能被重复使用（都叫 v1.0.0），日期不会。
    "compare_by_date": True,
}


# --------------------------------------------------------------------------- #
# 服务端版本 / 加载器自动检测（v1.1）
# --------------------------------------------------------------------------- #
# 各加载器在 Release 资产名里的标识
LOADER_TOKENS = ("neoforge", "forge", "fabric")

# 加载器 → 对应资产名里的标识（fabric 的文件名是 keleserverlink-fabric-…）
LOADER_ALIAS = {
    "neoforge": "neoforge",
    "forge": "forge",
    "fabric": "fabric",
    "quilt": "fabric",     # Quilt 兼容 Fabric
}


def detect_minecraft_version(server: PluginServerInterface) -> str:
    """检测服务端 MC 版本。

    依次尝试：
      1. MCDR 解析出的 server_information.version（从服务端启动输出提取，最准）；
      2. 服务端目录里的 jar 名（forge-1.20.1-47.2.0.jar / fabric-server-*.jar …）；
      3. 已安装的 keleserverlink 包名（keleserverlink-26.4-fabric-….jar）。

    第 3 条对**面板服**很关键：这类服务端往往没有独立的启动 jar，
    只有 mods 目录，靠前两条都拿不到版本。
    """
    try:
        info = server.get_server_information()
        v = getattr(info, "version", None)
        if v:
            m = re.match(r"\s*(\d+(?:\.\d+)*)", str(v))
            if m:
                return m.group(1)
    except Exception:
        pass
    # 回退：服务端目录里的 jar 名（forge-1.20.1-47.2.0.jar / fabric-server-*.jar）
    # 优先匹配「已知加载器前缀 + 版本号」的形态，避免把别的数字
    # （如 universal jar 的构建号）当成 MC 版本。
    try:
        d = _server_dir(server)
        for n in sorted(os.listdir(d)):
            if not n.endswith(".jar"):
                continue
            if n.startswith("keleserverlink"):
                continue
            for pat in (r"^(?:neoforge|forge|fabric-server|fabric|quilt)[-.]"
                        r"(\d+\.\d+(?:\.\d+)?)",
                        r"^minecraft_server[.-](\d+\.\d+(?:\.\d+)?)",
                        r"(\d+\.\d+\.\d+)"):
                m = re.search(pat, n, re.IGNORECASE)
                if m:
                    return m.group(1)
    except Exception:
        pass
    # 再回退：已安装的官方包名（面板服没有服务端 jar 时的主要来源）。
    try:
        folder = _mods_dir(server, "mods")
        for name in sorted(os.listdir(folder)):
            m = re.match(r"^keleserverlink-([\d]+(?:\.[\d]+)*)-(?:fabric|neoforge|forge)-",
                         name)
            if m:
                return m.group(1)
    except Exception:
        pass
    return ""


def detect_loader(server: PluginServerInterface) -> str:
    """检测服务端加载器（neoforge / forge / fabric）。

    判据（按可靠性排序）：
    1. 服务端目录里有 {@code neoforge-*.jar} / {@code forge-*.jar}
       / {@code fabric-server-*.jar} → 对应加载器；
    2. mods 目录里有 {@code neoforge-*.jar}（NeoForge 的版本 jar 放 mods）
       / {@code forge-*.jar}；
    3. **已安装的 keleserverlink 包名**里的加载器标识
       （{@code keleserverlink-26.4-fabric-*.jar} → fabric）——
       面板服常常前两条都失效，这条最可靠；
    4. 启动脚本或服务端目录里的 universal jar。
    """
    dirs = []
    try:
        dirs.append(_server_dir(server))
    except Exception:
        pass
    try:
        dirs.append(_mods_dir(server, "mods"))
    except Exception:
        pass
    for d in dirs:
        try:
            names = os.listdir(d)
        except Exception:
            continue
        for n in names:
            low = n.lower()
            if not low.endswith(".jar"):
                continue
            if low.startswith("neoforge-") or "neoforge-" in low:
                return "neoforge"
            if low.startswith("forge-") or "forge-" in low:
                # neoforge 已先判掉，剩下的是 forge
                return "forge"
            if "fabric-server" in low or low.startswith("fabric-"):
                return "fabric"
    # 从已安装的官方包名反推加载器（面板服的主要来源）。
    try:
        folder = _mods_dir(server, "mods")
        for name in sorted(os.listdir(folder)):
            m = re.match(r"^keleserverlink-[\d.]+-(fabric|neoforge|forge)-", name)
            if m:
                return m.group(1)
    except Exception:
        pass
    # 服务端本体是 universal jar 时，看 libs 里的加载器
    return ""


def asset_pattern_for(loader: str, mc_version: str = '') -> str:
    """按加载器生成资产匹配模式。

    资产命名：keleserverlink-&lt;mc版本&gt;-&lt;加载器&gt;-&lt;版本&gt;.jar
    例：keleserverlink-26.4-fabric-1.0.4.jar / keleserverlink-1.21.1-neoforge-1.0.4.jar
    """
    tok = LOADER_ALIAS.get(loader.lower(), loader.lower())
    mc = re.escape(mc_version) if mc_version else r'\d+(?:\.\d+)+'
    platform = re.escape(tok) if tok else r'(?:fabric|neoforge|forge)'
    return rf'^keleserverlink-{mc}-{platform}-.+\.jar$'


def _version_key(name):
    """比较官方包版本；同版本重发仍交给内容比对。"""
    match = re.fullmatch(r'keleserverlink-[\d.]+-(?:fabric|neoforge|forge)-v?(\d+)\.(\d+)\.(\d+)(?:[-.]?(alpha|beta|rc)(\d*))?\.jar', name, re.I)
    if not match:
        return None
    major, minor, patch, phase, serial = match.groups()
    rank = {'alpha': 0, 'beta': 1, 'rc': 2, '': 3}
    return int(major), int(minor), int(patch), rank[(phase or '').lower()], int(serial or 0)


def asset_name_for(mc_version: str, loader: str, tag: str) -> str:
    """按规则拼出资产文件名（网页方式拿不到 assets 列表时用）。"""
    version = tag[1:] if tag[:1] in ("v", "V") else tag
    tok = LOADER_ALIAS.get(loader.lower(), loader.lower())
    return f"keleserverlink-{mc_version}-{tok}-{version}.jar"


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


def resolve_runtime_config(server: PluginServerInterface, cfg: dict) -> dict:
    """把 'auto' 占位解析成实际值（v1.1）。

    - {@code minecraft_version: "auto"} → 检测服务端 MC 版本
    - {@code loader: "auto"} → 检测加载器
    - {@code asset_pattern} → 按检测到的加载器重新生成

    结果写回 cfg（内存副本，不落盘 —— 用户改配置仍然优先）。
+
+    检测顺序（越靠前越可靠）：
+      1. MCDR 解析出的服务端版本 / 目录里的服务端 jar 名；
+      2. mods 目录里**已安装的 keleserverlink 包名**（最可靠的自证：
+         包名里就带着 MC 版本和加载器）；
+      3. 兜底默认值（1.21.1 + neoforge），并在日志里明确提示。
+
+    第 3 步不能省：检测不到就直接放弃更新，会让「auto」配置的用户
+    永远拿不到更新（真机反馈：无法自动检测游戏版本）。
    """
    mc = str(cfg.get("minecraft_version", "auto")).strip()
    loader = str(cfg.get("loader", "auto")).strip().lower()

    cfg = dict(cfg)
    local_mc, local_loader = '', ''
    if mc == 'auto' or loader == 'auto':
        # 从 mods 目录里已安装的官方包名反推 MC 版本与加载器。
        # 包名形如 keleserverlink-<mc>-<loader>-<version>.jar，是最可靠的自证。
        folder = _mods_dir(server, cfg.get('mods_dir', 'mods'))
        found = set()
        try:
            for name in os.listdir(folder):
                m = re.match(r'^keleserverlink-([\d]+(?:\.[\d]+)*)-(fabric|neoforge|forge)-', name)
                if m:
                    found.add(m.groups())
        except Exception:
            pass
        if len(found) == 1:
            local_mc, local_loader = next(iter(found))
        elif len(found) > 1:
            server.logger.info("[Updater] mods 目录里有多个版本的 keleserverlink，"
                               "请在配置中显式指定 minecraft_version 和 loader")

    if mc == "auto":
        detected = detect_minecraft_version(server)
        if detected:
            mc = detected
            server.logger.info(f"[Updater] 自动检测到服务端 MC 版本：{mc}")
        else:
            mc = local_mc or "1.21.1"
            if not local_mc:
                server.logger.warning(
                    "[Updater] 未能自动检测 MC 版本，回退 1.21.1"
                    "（可在 config.json 里显式填写 minecraft_version）")

    if loader == "auto":
        detected = detect_loader(server)
        if detected:
            loader = detected
            server.logger.info(f"[Updater] 自动检测到服务端加载器：{loader}")
        else:
            loader = local_loader or "neoforge"
            if not local_loader:
                server.logger.warning(
                    "[Updater] 未能自动检测加载器，回退 neoforge"
                    "（可在 config.json 里显式填写 loader）")

    cfg["minecraft_version"] = mc
    cfg["loader"] = loader
    cfg["_detected_loader"] = loader
    cfg["asset_pattern"] = asset_pattern_for(loader, mc)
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


def _opener(cfg: dict):
    """按配置构建 opener（可选代理）。

    - 配了 ``proxy`` → 只走这个代理，不理会环境变量（机房用户可显式指定）；
    - 没配 → **跟随系统/环境变量代理**（``ProxyHandler()`` 空参数即读取
      ``http_proxy`` / ``https_proxy``），这是大多数面板服的实际情况。

    注意：无论哪种情况都不会绕过系统代理去裸连，避免用户在有代理的
    网络里连接超时。
    """
    proxy = str(cfg.get("proxy") or "").strip()
    if proxy:
        return urllib.request.build_opener(
            urllib.request.ProxyHandler({"http": proxy, "https": proxy}))
    return urllib.request.build_opener(urllib.request.ProxyHandler())


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """不跟随重定向：把 302 当成正常响应返回。

    取 tag 只需要 Location 头；跟随重定向意味着要下载整个页面，
    机房网络下传输上百 KB 极易被 SSL 掐断。
    """

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _opener_no_redirect(cfg: dict):
    """构建不跟随重定向的 opener（仍保留代理设置）。"""
    proxy = str(cfg.get("proxy") or "").strip()
    handlers = [urllib.request.ProxyHandler({"http": proxy, "https": proxy})] if proxy \
        else [urllib.request.ProxyHandler()]
    return urllib.request.build_opener(_NoRedirect(), *handlers)


def _open(cfg: dict, url: str, method: str = "GET", headers: dict = None,
          timeout: int = None, stream: bool = False, no_redirect: bool = False):
    """带重试的 HTTP 请求。

    网络抖动（SSL EOF、读超时、5xx）在服务器机房很常见，单次失败就放弃
    会让「检查更新」成功率极低。这里对可重试的错误做指数退避重试；
    4xx（401/403/404/422）属于请求本身有问题，重试没有意义，直接抛出。

    返回 ``(response, data)``；``stream=True`` 时 data 为 None，由调用方
    自己读流并负责关闭。
    """
    times = max(1, int(cfg.get("retry_times", 3)))
    backoff = float(cfg.get("retry_backoff", 1.6))
    timeout = int(timeout or cfg.get("timeout_seconds", 8))
    last = None
    for attempt in range(1, times + 1):
        # 开服场景有总时限：剩余时间不够一次请求就立刻放弃，
        # 避免单个慢请求把开服拖到触发 watchdog。
        left = _budget_left()
        if left is not None:
            if left <= 0.3:
                raise TimeoutError("开服时限已到，跳过本次更新")
            timeout = min(timeout, max(1, int(left)))
        req = urllib.request.Request(url, method=method, headers={
            "User-Agent": "kele-mod-updater", "Connection": "close",
            **(headers or {})})
        try:
            opener = _opener_no_redirect(cfg) if no_redirect else _opener(cfg)
            resp = opener.open(req, timeout=timeout)
            if stream:
                return resp, None
            data = resp.read()
            resp.close()
            return resp, data
        except urllib.error.HTTPError as e:
            # 不跟随重定向时，urllib 会把 302 抛成 HTTPError。
            # 这种情况响应本身就是要的信息（Location 头），不算失败。
            if no_redirect and e.code in (301, 302, 303, 307, 308):
                return e, None
            try:
                e.close()
            except Exception:
                pass
            if e.code in (400, 401, 403, 404, 422):
                raise
            last = e
        except Exception as e:
            last = e
        if attempt < times:
            wait = backoff ** (attempt - 1)
            left = _budget_left()
            if left is not None:
                if left <= 0.3:
                    raise TimeoutError("开服时限已到，跳过本次更新")
                wait = min(wait, left)
            time.sleep(wait)
    raise last if last else RuntimeError("请求失败")


def _get_json(cfg: dict, url: str, headers: dict = None):
    _, data = _open(cfg, url, headers=headers)
    return json.loads(data.decode("utf-8"))


def _get_json_multi(cfg: dict, url: str, headers: dict = None):
    """取 JSON，依次尝试官方 API 和 API 镜像。

    网页镜像（gh-proxy 等）只代理 github.com，转不到 api.github.com，
    所以 API 路径单独用 API 镜像列表。两者都失败才抛异常。
    """
    single = dict(cfg, retry_times=1)
    errors = []
    for candidate in _api_mirror_urls(cfg, url):
        if _abort_requested():
            raise TimeoutError("开服时限已到，放弃本次更新")
        try:
            _, data = _open(single, candidate, headers=headers)
            return json.loads(data.decode("utf-8"))
        except Exception as e:
            errors.append(f"{candidate.split('/')[2]}: {e}")
    raise RuntimeError("所有 API 源均失败：" + "；".join(errors[:3]))


def _api_mirror_urls(cfg: dict, url: str):
    """API 请求的候选地址：官方源在前，API 镜像在后。"""
    yield url
    if "api.github.com" not in url:
        return
    for raw in (cfg.get("api_mirrors") or []):
        prefix = str(raw).strip()
        if not prefix:
            continue
        if "{url}" in prefix:
            yield prefix.replace("{url}", url)
            continue
        if not prefix.endswith("/"):
            prefix += "/"
        yield prefix + url


def fetch_latest_tag_via_web(cfg: dict):
    """通过网页重定向取最新 tag。

    github.com/{repo}/releases/latest 会 302 到 .../releases/tag/vX.Y.Z。

    **只读 302 的 Location 头，不跟随重定向下载整个页面** ——
    跟随重定向意味着要下载上百 KB 的 HTML，机房网络下极易在传输中途
    被 SSL 掐断（真机：302 成功、跟随重定向时 UNEXPECTED_EOF）。
    只取响应头就能拿到 tag，传输量从上百 KB 降到几 KB。

    机房网络不稳时依次尝试官方源和镜像源；全都失败才返回 None，
    由调用方退到 API 路径。
    """
    url = f"https://github.com/{cfg['repo']}/releases/latest"
    single = dict(cfg, retry_times=1)
    errors = []
    for candidate in _mirror_urls(cfg, url):
        if _abort_requested():
            raise TimeoutError("开服时限已到，放弃本次更新")
        try:
            resp, _ = _open(single, candidate, headers={"Accept": "text/html"},
                            no_redirect=True)
            location = resp.headers.get("Location") or ""
            final = resp.geturl() or ""
            resp.close()
            # 302 的 Location 里直接带 tag；没拿到就退回最终 URL 解析。
            m = re.search(r"/tag/([^/?#]+)", location or "")
            if not m:
                m = re.search(r"/tag/([^/?#]+)", final)
            if m:
                return m.group(1).strip()
            errors.append(f"{candidate.split('/')[2]}: 未取到 tag")
        except TimeoutError:
            raise
        except Exception as e:
            errors.append(f"{candidate.split('/')[2]}: {e}")
    print(f"[Updater] 网页方式取 tag 失败: {'; '.join(errors[:3])}")
    return None


def asset_from_tag(cfg: dict, tag: str):
    """按文件名规则从 tag 拼出资产（网页方式拿不到 assets 列表时用）。

    规则：keleserverlink-&lt;mc版本&gt;-&lt;加载器&gt;-&lt;版本&gt;.jar，版本 = tag 去掉 v。

    MC 版本和加载器必须来自**已解析**的配置（auto 要先解析成实际值），
    否则会拼出 ``keleserverlink-auto-neoforge-*.jar`` 这种不存在的文件名。
    """
    version = tag[1:] if tag[:1] in ("v", "V") else tag
    mc = str(cfg.get("minecraft_version", "") or "").strip()
    loader = str(cfg.get("loader", "") or "").strip().lower()
    if loader in ("", "auto"):
        loader = str(cfg.get("_detected_loader", "") or "").strip().lower() or "neoforge"
    if not mc or mc == "auto":
        # 版本没解析出来就没法拼文件名，交给调用方走 API 路径。
        raise RuntimeError("尚未解析出 MC 版本，无法按文件名定位资产")
    name = asset_name_for(mc, loader, version)
    url = f"https://github.com/{cfg['repo']}/releases/download/{tag}/{name}"
    return {"name": name, "browser_download_url": url, "tag_name": tag}


def _release_tags_via_feed(cfg: dict):
    """从 releases.atom 取最近的 tag 列表（含预发布）。

    **不消耗 API 额度、不需要令牌** —— 匿名 API 只有 60 次/小时且很容易
    被同机其他程序耗尽（真机：403 rate limit exceeded）。
    Atom feed 不限流，实测 0.7 秒返回。
    """
    url = f"https://github.com/{cfg['repo']}/releases.atom"
    single = dict(cfg, retry_times=1)
    errors = []
    for candidate in _mirror_urls(cfg, url):
        if _abort_requested():
            raise TimeoutError("开服时限已到，放弃本次更新")
        try:
            _, data = _open(single, candidate)
            text = data.decode("utf-8", "replace")
            tags = re.findall(r"releases/tag/([^\"<>\s]+)", text)
            if tags:
                return tags
            errors.append(f"{candidate.split('/')[2]}: 未解析到 tag")
        except Exception as e:
            errors.append(f"{candidate.split('/')[2]}: {e}")
    print(f"[Updater] Atom feed 取 tag 失败: {'; '.join(errors[:3])}")
    return []


def _release_assets_via_page(cfg: dict, tag: str):
    """从 releases/expanded_assets/{tag} 取该发行的资产名列表。

    同样绕开 API 额度限制，实测 0.7 秒返回完整的资产清单。
    """
    url = f"https://github.com/{cfg['repo']}/releases/expanded_assets/{tag}"
    single = dict(cfg, retry_times=1)
    for candidate in _mirror_urls(cfg, url):
        if _abort_requested():
            raise TimeoutError("开服时限已到，放弃本次更新")
        try:
            _, data = _open(single, candidate)
            text = data.decode("utf-8", "replace")
            names = re.findall(r"/releases/download/[^\"]+/([^\"/]+)", text)
            if names:
                return names
        except Exception:
            continue
    return []


def _release_via_web(cfg: dict, tag: str):
    """用网页方式构造一个 release 对象（含资产列表），完全不用 API。"""
    names = _release_assets_via_page(cfg, tag)
    if not names:
        return None
    assets = []
    for n in names:
        if not n.endswith(".jar") and not n.endswith(".mcdr"):
            continue
        assets.append({
            "name": n,
            "browser_download_url":
                f"https://github.com/{cfg['repo']}/releases/download/{tag}/{n}",
            "state": "uploaded",
        })
    if not assets:
        return None
    preview = _preview_release({"tag_name": tag}, assets[0]["name"])
    return {
        "id": tag,
        "tag_name": tag,
        "name": tag,
        "draft": False,
        "prerelease": preview,
        "assets": assets,
    }


def fetch_release(cfg: dict) -> dict:
    """取最新的 Release（或预发布）。网络/JSON 异常向上抛，由调用方兜底。

    优先网页方式（Atom feed + expanded_assets，**不消耗 API 额度**）；
    网页方式失败再退 GitHub API（可配 token / 镜像）。
    """
    repo = cfg["repo"]
    # 预发布只能走列表接口（网页 latest 只给正式版），但两者都有网页路径。
    if cfg.get("prefer_web", True) and not cfg.get("include_prerelease"):
        try:
            tag = fetch_latest_tag_via_web(cfg)
            if tag:
                # expanded_assets 能拿到真实资产列表，优先用；拿不到再按文件名拼。
                release = _release_via_web(cfg, tag)
                if release:
                    return release
                return asset_from_tag(cfg, tag)
        except TimeoutError:
            # 开服时限已到：不要再退到 API 路径（会再花一遍时间）。
            raise
        except Exception as e:
            print(f"[Updater] web latest failed: {e!r}")
    if cfg.get("include_prerelease"):
        tags = _release_tags_via_feed(cfg)
        for tag in tags:
            try:
                release = _release_via_web(cfg, tag)
            except Exception:
                release = None
            if release and pick_asset(release, cfg['asset_pattern']):
                return release
        # 网页路径没拿到，退回 API。
        url = f"https://api.github.com/repos/{repo}/releases?per_page=20"
        data = _get_json_multi(cfg, url, _headers(cfg))
        for release in data:
            if not release.get('draft') and pick_asset(release, cfg['asset_pattern']):
                return release
        raise RuntimeError("最近 20 个发行版中没有匹配当前 MC 版本和加载器的包")
    url = f"https://api.github.com/repos/{repo}/releases/latest"
    return _get_json_multi(cfg, url, _headers(cfg))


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


def _mirror_urls(cfg: dict, url: str):
    """生成下载候选地址：官方源在前，配置的镜像依次在后。

    国内机房直连 GitHub 经常超时（真机：1.9MB 的 jar 下载必 timed out）。
    镜像采用**前缀式**：把原地址接在镜像前缀后面，例如

      ``https://gh-proxy.com/`` + ``https://github.com/a/b.jar``
      → ``https://gh-proxy.com/https://github.com/a/b.jar``

    实测 gh-proxy.com 与 ghproxy.net 均可用；失败会自动换下一个源。
    """
    yield url
    if "github.com" not in url:
        return
    for raw in (cfg.get("download_mirrors") or []):
        prefix = str(raw).strip()
        if not prefix:
            continue
        if "{url}" in prefix:
            yield prefix.replace("{url}", url)
            continue
        if not prefix.endswith("/"):
            prefix += "/"
        yield prefix + url


def download(server: PluginServerInterface, cfg: dict, url: str, dest: str, progress=None):
    """下载到临时文件，成功后再原子替换。

    逐个尝试候选源（官方 → 镜像），每个源都有独立的下载超时。
    **单个源不再内部重试**：机房网络不稳时，快速换源比死磕一个源更快，
    三个镜像轮一圈通常几秒内就能拿到文件。

    下载过程**按字节汇报进度**（每 256KB 一次）——2MB 的包在慢速链路上
    要好几秒，没有进度输出用户会以为卡死（真机反馈）。
    """
    def say(text):
        if progress:
            try:
                progress(text)
            except Exception:
                pass

    tmp = dest + ".part"
    timeout = max(30, int(cfg.get("download_timeout_seconds", 120)))
    # 单源不重试，靠多源轮换提升成功率。
    single = dict(cfg, retry_times=1)
    errors = []
    for candidate in _mirror_urls(cfg, url):
        if _abort_requested():
            raise TimeoutError("开服检查已超时，放弃下载")
        source = "官方源" if candidate == url else candidate.split("/")[2]
        try:
            resp, _ = _open(single, candidate, stream=True, timeout=timeout)
            total = int(resp.headers.get("Content-Length") or 0)
            done = 0
            last_report = 0
            with resp, open(tmp, "wb") as f:
                # 大块读取：每次 256KB，减少慢速链路上的读操作次数，
                # 避免单次 socket 读超过超时而被掐断。
                while True:
                    chunk = resp.read(256 * 1024)
                    if not chunk:
                        break
                    f.write(chunk)
                    done += len(chunk)
                    if done - last_report >= 256 * 1024:
                        last_report = done
                        if total:
                            say(f"下载中 {source}：{done // 1024}/{total // 1024} KB")
                        else:
                            say(f"下载中 {source}：{done // 1024} KB")
            size = os.path.getsize(tmp)
            if total and size != total:
                raise ValueError(f"下载不完整，预期 {total} 字节，实际 {size} 字节")
            _validate_mod_jar(tmp, cfg.get("loader", ""))
            if size < 1024:
                os.remove(tmp)
                raise RuntimeError(f"下载文件过小（{size} 字节），可能不是 jar")
            os.replace(tmp, dest)
            source = "官方源" if candidate == url else candidate.split("/")[2]
            server.logger.info(f"[Updater] 已下载 {os.path.basename(dest)}"
                               f"（{size} 字节，来源：{source}）")
            return
        except Exception as e:
            errors.append(f"{candidate.split('/')[2]}: {e}")
            try:
                if os.path.exists(tmp):
                    os.remove(tmp)
            except Exception:
                pass
            server.logger.warning(f"[Updater] 下载源不可用，换下一个：{e}")
    raise RuntimeError("所有下载源均失败：" + "；".join(errors[:4]))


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


def remote_info(cfg: dict, url: str):
    """远端资产的 (Last-Modified 时间戳, Content-Length, 内容 MD5)。

    **必须加 cache-busting 参数**：GitHub 下载 URL 走 CDN，同名资产覆盖重传
    后 CDN 仍可能返回旧数据（实测 API 显示 247667，HEAD 却是缓存里的 245643）。
    加个时间戳 query 促使回源。

    MD5 来自 Azure Blob 的 x-ms-blob-content-md5（Base64），是文件内容的
    真实摘要 —— 用它判断「是不是同一个文件」，不受大小变化、上传时间、
    CDN 缓存影响。

    机房网络差时 HEAD 更容易失败，所以：先试官方源，再依次试镜像；
    全部失败则用 GET 只取响应头（读 1 字节就断开）。
    """
    import time
    bust = url + ("&" if "?" in url else "?") + f"t={int(time.time()*1000)}"
    timeout = max(15, int(cfg.get("timeout_seconds", 8)))
    single = dict(cfg, retry_times=1)
    errors = []
    for candidate in _mirror_urls(cfg, bust):
        if _abort_requested():
            raise TimeoutError("开服时限已到，放弃本次更新")
        try:
            resp, _ = _open(single, candidate, method="HEAD", timeout=timeout)
            lm = resp.headers.get("Last-Modified")
            size = int(resp.headers.get("Content-Length") or 0)
            md5 = resp.headers.get("x-ms-blob-content-md5")
            resp.close()
            ts = 0.0
            if lm:
                import email.utils
                ts = email.utils.parsedate_to_datetime(lm).timestamp()
            return ts, size, (md5.strip() if md5 else None)
        except Exception as e:
            errors.append(f"{candidate.split('/')[2]}: {e}")
    # HEAD 全失败 → 用 GET 读响应头（只读 1 字节就断开，不下载整个文件）。
    if _abort_requested():
        raise TimeoutError("开服时限已到，放弃本次更新")
    try:
        resp, _ = _open(single, bust, method="GET", timeout=timeout, stream=True)
        lm = resp.headers.get("Last-Modified")
        size = int(resp.headers.get("Content-Length") or 0)
        md5 = resp.headers.get("x-ms-blob-content-md5")
        try:
            resp.read(1)
        except Exception:
            pass
        resp.close()
        ts = 0.0
        if lm:
            import email.utils
            ts = email.utils.parsedate_to_datetime(lm).timestamp()
        return ts, size, (md5.strip() if md5 else None)
    except Exception as e:
        errors.append(f"GET: {e}")
    print(f"[Updater] 取远端信息失败: {'; '.join(errors[:3])}")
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


def _validate_mod_jar(path, loader):
    """拒绝代理错误页、截断包和不属于当前加载器的文件。"""
    manifests = {"fabric": "fabric.mod.json", "neoforge": "META-INF/neoforge.mods.toml",
                 "forge": "META-INF/mods.toml"}
    with zipfile.ZipFile(path) as jar:
        expected = manifests.get(loader.lower())
        if (expected and expected not in jar.namelist()) or not any(
                m in jar.namelist() for m in manifests.values()):
            raise ValueError("模组包与加载器不匹配")
        if "com/kele/serverlink/core/ServerLinkCore.class" not in jar.namelist() or jar.testzip():
            raise ValueError("不是完整的 ServerLink 模组包")


def install(server: PluginServerInterface, cfg: dict, asset: dict, mods_dir: str,
            progress=None) -> str:
    """在同一文件系统暂存旧版，全部移出后才启用新包，失败则回滚。"""
    name = asset["name"]
    target = os.path.join(mods_dir, name)
    os.makedirs(mods_dir, exist_ok=True)
    if os.path.isfile(target):
        local_md5 = _md5_of_file(target)
        remote_md5 = remote_info(cfg, asset["browser_download_url"])[2]
        if local_md5 and remote_md5 and local_md5 == remote_md5:
            return name

    # 同时兼容旧版 loader 在前的文件名，勿误移同前缀的附属模组。
    official = re.compile(
        r"keleserverlink-(?:[\d.]+-(?:fabric|neoforge|forge)|(?:fabric|neoforge|forge)-[\d.]+)"
        r"-v?\d[^/]*\.jar", re.I)
    backup_dir = os.path.join(mods_dir, ".backup")
    os.makedirs(backup_dir, exist_ok=True)
    stage = tempfile.mkdtemp(prefix="update-", dir=backup_dir)
    pending = os.path.join(stage, "incoming.download")
    moved = []
    try:
        download(server, cfg, asset["browser_download_url"], pending, progress)
        _require_not_aborted("安装 mod")
        old_paths = set(installed_jars(mods_dir, cfg["asset_pattern"]))
        for n in os.listdir(mods_dir):
            if n == name or (official.fullmatch(n) and "sources" not in n):
                old_paths.add(os.path.join(mods_dir, n))
        for old in sorted(old_paths):
            if not os.path.isfile(old):
                continue
            saved = os.path.join(stage, os.path.basename(old))
            os.replace(old, saved)
            moved.append((old, saved))
        _require_not_aborted("启用 mod")
        os.replace(pending, target)
    except Exception:
        failed = []
        for old, saved in reversed(moved):
            try:
                os.replace(saved, old)
            except OSError:
                failed.append(saved)
        if failed:
            raise RuntimeError(f"更新失败，以下旧包须手动恢复：{failed}")
        shutil.rmtree(stage, ignore_errors=True)
        raise

    if cfg.get("keep_backup", True) and moved:
        server.logger.info(f"[Updater] 旧版已备份至 {stage}")
    else:
        shutil.rmtree(stage, ignore_errors=True)
    return name


def _plugin_asset_url(cfg, tag):
    """插件和模组版本独立，优先匹配该 Release 中带版本的资产。

    走**网页路径**（releases/expanded_assets）而不是 API：API 匿名额度只有
    60 次/小时且容易触发限流（真机：403 rate limit exceeded），而网页路径
    实测 0.5 秒返回且不限流。API 只作为兜底。
    """
    base = f"https://github.com/{cfg['repo']}/releases/download/{tag}/"
    try:
        names = _release_assets_via_page(cfg, tag)
        versions = [n for n in names if re.fullmatch(r"kele_mod_updater-v[0-9]+(?:[.][0-9]+)+[.]mcdr", n)]
        if versions:
            return base + max(versions, key=lambda n: tuple(map(int, re.findall(r"[0-9]+", n))))
        if "kele_mod_updater.mcdr" in names:
            return base + "kele_mod_updater.mcdr"
    except Exception:
        pass
    try:
        release = _get_json_multi(cfg, f"https://api.github.com/repos/{cfg['repo']}/releases/tags/{tag}",
                                  {"User-Agent": "kele-mod-updater"})
        names = [a.get("name", "") for a in release.get("assets", [])]
        versions = [n for n in names if re.fullmatch(r"kele_mod_updater-v[0-9]+(?:[.][0-9]+)+[.]mcdr", n)]
        if versions:
            return base + max(versions, key=lambda n: tuple(map(int, re.findall(r"[0-9]+", n))))
    except Exception:
        pass
    return base + f"kele_mod_updater-v{VERSION}.mcdr"


def _plugin_local_path(server=None):
    """定位当前正在运行的插件文件。

    优先用 MCDR 的权威接口 ``get_plugin_file_path`` —— 它返回的正是被加载的
    那个文件，热更新换名后依然准确。拿不到时再按目录扫描兜底。

    旧实现只在 plugins 目录里找固定名字（kele_mod_updater-v1.1.mcdr），
    一旦热更新把文件换了名字，下次就找不到自己，只能报「本地插件未找到」。
    """
    if server is not None:
        try:
            path = server.get_plugin_file_path("kele_mod_updater")
            if path and os.path.isfile(path):
                return path
        except Exception:
            pass
    here = os.path.dirname(os.path.abspath(__file__))
    for folder in (here, os.path.dirname(here)):
        candidates = []
        try:
            for name in os.listdir(folder):
                if re.fullmatch(r"kele_mod_updater(?:-v[0-9.]+)*(?:\.[0-9]+)?[.]mcdr", name):
                    candidates.append(os.path.join(folder, name))
        except Exception:
            continue
        # 优先固定版本名，其次取最新修改时间的一个。
        for name in (f"kele_mod_updater-v{VERSION}.mcdr", "kele_mod_updater.mcdr"):
            for path in candidates:
                if os.path.basename(path) == name:
                    return path
        if candidates:
            return max(candidates, key=os.path.getmtime)
    return None


def _md5_of_file(path):
    """文件内容的 Base64 MD5（与 remote_info/local_jar_md5 同格式）。"""
    try:
        import hashlib
        import base64
        with open(path, "rb") as f:
            return base64.b64encode(hashlib.md5(f.read()).digest()).decode()
    except Exception:
        return None


def _plugin_needs_update(server, cfg, tag):
    """独立判断插件自身是否需要更新 → (need: bool, detail: str)。

    即使 mod jar 内容一致（覆盖发版时版本号不变），插件代码也可能变了，
    必须单独比对，否则用户永远拿不到修好的插件。
    """
    url = _plugin_asset_url(cfg, tag)
    _, remote_size, remote_md5 = remote_info(cfg, url)
    local = _plugin_local_path(server)
    if not local:
        return True, "本地插件文件未找到"
    local_md5 = _md5_of_file(local)
    if remote_md5 and local_md5:
        if local_md5 == remote_md5:
            return False, "插件内容一致"
        return True, f"插件 MD5 不同（{local_md5[:8]} → {remote_md5[:8]}）"
    local_size = os.path.getsize(local) if os.path.isfile(local) else 0
    if remote_size > 0 and local_size > 0:
        if local_size == remote_size:
            return False, "插件大小一致（无 MD5，视为相同）"
        return True, f"插件大小不同（{local_size} → {remote_size}）"
    # 啥都拿不到 → 报"需要更新"没意义，交给调用方按失败处理
    return False, "无法比较插件（远端信息缺失）"


def _self_update_plugin(server, cfg, tag):
    """下载插件新版本并热切换；返回是否完成切换（用户无需任何操作）。

    **绝不能覆盖正在运行的 .mcdr 文件。**

    旧实现用 ``os.replace(tmp, local)`` 直接替换运行中的插件包。MCDR 用
    zipimport 从同一个文件读源码，而 zipimport 会缓存该文件的目录表；文件
    被替换后缓存指向新文件、Python 却按旧偏移解压，读到被截断的数据流，
    于是抛 ``zlib.error: Error -5 while decompressing data``。这条异常发生在
    MCDR 的 watchdog 里，会连带把 watchdog 自身打崩（真机日志：TaskExecutor
    线程无响应 + WatchDog 反复报 Error ticking watch dog）。

    现在改成完全安全的热切换：
      1. 新版下载到**同目录的新文件**（带版本号），运行中的文件零改动；
      2. 卸载旧插件后调用 MCDR 的 ``load_plugin`` 加载新版；
      3. 加载成功后删除旧文件。

    任何一步失败都回退：重新加载旧插件继续运行，不影响开服。
    """
    local = _plugin_local_path(server)
    if not local:
        server.logger.warning("[Updater] 找不到本地 .mcdr，跳过插件自更新")
        return False
    url = _plugin_asset_url(cfg, tag)
    folder = os.path.dirname(local)
    remote_name = url.rsplit("/", 1)[1]
    version = re.search(r"kele_mod_updater-v([0-9]+(?:[.][0-9]+)*)[.]mcdr", remote_name)
    final_name = f"kele_mod_updater-v{version.group(1) if version else VERSION}.mcdr"
    # **下载用的临时名必须唯一且与运行中的文件不同**：
    # 覆盖运行中的 .mcdr 就是把 MCDR watchdog 打崩的根因。
    target = os.path.join(folder, f"{final_name[:-5]}.{_secrets.randbits(96)}.mcdr")
    tmp = target + ".part"
    try:
        # 插件包也要走镜像和独立下载超时，否则大文件同样会 timed out。
        timeout = max(30, int(cfg.get("download_timeout_seconds", 120)))
        single = dict(cfg, retry_times=1)
        errors = []
        downloaded = False
        for candidate in _mirror_urls(cfg, url):
            if _abort_requested():
                raise TimeoutError("开服时限已到，放弃本次更新")
            try:
                resp, _ = _open(single, candidate, stream=True, timeout=timeout)
                with resp, open(tmp, "wb") as f:
                    shutil.copyfileobj(resp, f, length=256 * 1024)
                downloaded = True
                break
            except Exception as e:
                errors.append(f"{candidate.split('/')[2]}: {e}")
                try:
                    if os.path.exists(tmp):
                        os.remove(tmp)
                except Exception:
                    pass
        if not downloaded:
            raise RuntimeError("所有下载源均失败：" + "；".join(errors[:4]))
        if os.path.getsize(tmp) < 1024:
            os.remove(tmp)
            server.logger.warning("[Updater] 插件下载内容过小，放弃自更新")
            return False
        import zipfile
        with zipfile.ZipFile(tmp) as package:
            meta = json.loads(package.read("mcdreforged.plugin.json"))
            if meta.get("id") != "kele_mod_updater" or package.testzip() is not None:
                raise ValueError("更新包无效")
        os.replace(tmp, target)
        return _hot_swap_plugin(server, local, target, final_name)
    except Exception as e:
        try:
            if os.path.exists(tmp):
                os.remove(tmp)
        except Exception:
            pass
        server.logger.warning(f"[Updater] 插件自更新失败: {e}")
        return False


def _mcdr_load_path(server, filename):
    """MCDR 按 Path 原值筛选扫描结果；保留配置目录的相对/绝对形式。"""
    from pathlib import Path
    path = Path(filename)
    try:
        dirs = server.get_mcdr_config().get("plugin_directories", [])
    except (AttributeError, TypeError):
        dirs = []
    for directory in dirs:
        if Path(directory).resolve() == path.parent.resolve():
            return str(Path(directory) / path.name)
    return str(path)


def _active_package(server, plugin_id):
    path = server.get_plugin_file_path(plugin_id)
    return os.path.normcase(os.path.realpath(path)) if path else None


def _hot_swap_plugin(server, local: str, new_file: str, final_name: str = None) -> bool:
    """只切换不同路径的包；MCDR 注册之后禁止再改名，否则 zipimport 路径失效。"""
    plugin_id = "kele_mod_updater"
    old = os.path.normcase(os.path.realpath(local))
    new = os.path.normcase(os.path.realpath(new_file))
    if old == new:
        return False
    try:
        load_path = _mcdr_load_path(server, new_file)
        if _active_package(server, plugin_id) != old:
            raise RuntimeError("当前插件路径已变化，取消切换")
        if not server.unload_plugin(plugin_id) or _active_package(server, plugin_id) is not None:
            raise RuntimeError("卸载未确认")
        if not server.load_plugin(load_path) or _active_package(server, plugin_id) != new:
            raise RuntimeError("新版未注册到预期路径")
    except Exception as exc:
        server.logger.warning(f"[Updater] 切换插件异常: {exc}")
        try:
            active = _active_package(server, plugin_id)
            if active is None:
                restored = server.load_plugin(_mcdr_load_path(server, local))
                active = _active_package(server, plugin_id)
                if not restored or active != old:
                    server.logger.error("[Updater] 旧插件恢复未确认，请检查插件列表和目录")
                else:
                    server.logger.info("[Updater] 已核实旧插件恢复，更新未生效")
            if active == new:
                # MCDR 返回失败时，路径登记并不等于插件已就绪。
                server.logger.error("[Updater] 新路径已登记但加载未确认，已保留新旧包，请检查插件列表")
            elif active in (old, None) and os.path.isfile(new_file):
                os.replace(new_file, new_file + ".failed")
            return False
        except Exception as recovery:
            server.logger.error(f"[Updater] 恢复或隔离失败，请检查插件目录: {recovery}")
            return False
    try:
        os.remove(local)
    except OSError as exc:
        server.logger.warning(f"[Updater] 新版已加载，但旧包未删除，请手动移出 {local}: {exc}")
    server.logger.info(f"[Updater] 插件已热更新为 {os.path.basename(new_file)}，无需重启 MCDR")
    return True


import secrets as _secrets
import threading as _threading
from time import monotonic as _now

_update_lock = _threading.Lock()
_pending = {}

# 开服检查的总时限（秒）。超过就放弃本次更新、用现有版本开服。
# MCDR 的 on_server_start_pre 跑在 TaskExecutor 同步线程上，卡住超过 10 秒
# 就会触发 MCDR 自带的 watchdog（真机日志：TaskExecutor 线程已经 10 秒
# 没有响应了）。宁可跳过更新，也不能拖住开服。
#
# 实现方式：每次网络请求都按**剩余时间**收敛，到点立刻放弃；同时
# 每一步都打日志，让用户看到进度而不是以为卡死。
STARTUP_BUDGET_SECONDS = 8.0
_startup_deadline = 0.0
_startup_aborted = _threading.Event()


def _budget_left():
    """剩余时限（秒）；<= 0 表示已超时。非开服场景返回 None。"""
    if _startup_deadline <= 0:
        return None
    return _startup_deadline - _now()


def _budget_exhausted():
    """开服时限是否已用尽。"""
    left = _budget_left()
    return left is not None and left <= 0.3


def _abort_requested():
    """开服检查是否已被放弃（超时）。放弃后不允许再改文件。"""
    return _startup_aborted.is_set() or _budget_exhausted()


def _require_not_aborted(stage: str):
    if _abort_requested():
        raise TimeoutError(f"{stage}：开服检查已超时，放弃本次更改")


def _preview_release(release, name):
    marker = r'(?i)(?:^|[-_.+\d])(?:alpha|beta|rc|preview|pre|snapshot|dev|test)(?=\d|[-_.+]|$)'
    return bool(release.get('prerelease') or re.search(marker, str(release.get('tag_name', ''))) or re.search(marker, name))


def _release_key(cfg, release, asset, mods_dir):
    # 同标签重新上传、切换加载器、变更目标目录都必须重新确认。
    assets = tuple(sorted(tuple(str(a.get(k, '')) for k in
        ('id', 'name', 'size', 'updated_at', 'digest', 'browser_download_url'))
        for a in release.get('assets', [])))
    return (cfg['repo'], os.path.abspath(mods_dir), release.get('id'), release.get('tag_name'),
            asset['name'], asset.get('browser_download_url'), assets)


def _waiting(actor):
    request = _pending.get(actor)
    if request and request[0] <= _now():
        _pending.pop(actor, None)
        return None
    return request


def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool, *, actor=None, code=None,
                     progress=None) -> tuple:
    if not _update_lock.acquire(blocking=False):
        return 'busy', '已有更新任务正在执行，请稍后再试。'
    try:
        expected = None
        if code is not None:
            request = _waiting(actor)
            if not actor or not request or request[1] != code:
                return 'invalid', '确认编号不匹配、已使用或已过期。请重新发送 !!klsl update。'
            expected = _pending.pop(actor)[2]
        elif actor and auto:
            _pending.pop(actor, None)
        # 手动更新会查找测试版；不写回配置，也不改变开服自动更新渠道。
        if actor:
            cfg = dict(cfg, include_prerelease=True)
        return _run_update(server, cfg, auto, actor, expected, progress)
    finally:
        _update_lock.release()


def _run_update(server, cfg, auto, actor, expected, progress=None):
    """检查并（可选）安装更新，返回 ``(status, detail)``。

    status 取值（命令层据此回复，**绝不再无条件说"重启生效"**）：
      - ``found``   发现新版本（auto=False，只报告未安装）
      - ``updated`` 真的替换了 mod jar 或插件文件
      - ``latest``  明确比对后确认两边都无需更新
      - ``failed``  网络失败 / 超时 / 查不到 —— **不能当成"已是最新"**

    所有异常都在这里兜住，绝不影响开服。

    ``progress`` 是可选的进度回调：每一步都调用一次，让用户看到
    「正在做什么」而不是以为卡死（真机反馈：没有实时进度显示）。
    """
    def say(text):
        if progress:
            try:
                progress(text)
            except Exception:
                pass

    # 自动检测服务端版本与加载器（v1.1）：配置里写 "auto" 时在此解析
    say("识别服务端版本与加载器…")
    try:
        cfg = resolve_runtime_config(server, cfg)
    except Exception as e:
        return 'failed', f'无法确定服务端信息，已跳过更新：{e}'
    if not cfg.get('minecraft_version') or not cfg.get('loader'):
        msg = '无法识别服务端，请在配置中指定 minecraft_version 和 loader，未安装。'
        server.logger.warning('[Updater] '+msg)
        return 'failed', msg
    mods_dir = _mods_dir(server, cfg["mods_dir"])
    try:
        # **二次确认时直接用已确认的目标**，不再重跑整个查询流程 ——
        # 重跑一次要多花二十多秒（真机反馈：confirm 后又完整检查了一遍）。
        if expected is not None and len(expected) >= 9:
            _, _, _, _, _, _, release, asset, tag = expected[:9]
            say(f"使用已确认的目标 {tag} / {asset.get('name', '?')}…")
        else:
            say(f"查询最新版本（目标 {cfg['minecraft_version']} / {cfg['loader']}）…")
            release = fetch_release(cfg)
            tag = release.get("tag_name", "?")
            asset = pick_asset(release, cfg["asset_pattern"])
            if asset is None:
                msg = f"Release {tag} 里没有匹配 {cfg['asset_pattern']} 的组件"
                server.logger.warning(f"[Updater] {msg}")
                return "failed", msg

        name = asset["name"]
        if release.get('draft'):
            return 'failed', '目标为草稿，未安装。'
        preview = _preview_release(release, name)
        key = _release_key(cfg, release, asset, mods_dir)
        if expected is not None and len(expected) < 9 and (not preview or key != expected[0]):
            return 'changed', '发行版本或文件已变化，未安装。请重新发送 !!klsl update 核对目标。'
        if preview and not cfg.get('include_prerelease'):
            return 'found', f'检测到测试版 {tag}，当前只接收正式版，已跳过。'

        target_version = _version_key(name)
        if target_version:
            for path in installed_jars(mods_dir, cfg['asset_pattern']):
                current_version = _version_key(os.path.basename(path))
                if current_version and current_version > target_version:
                    msg = f'本地版本高于 {tag}，已跳过模组和插件更新，避免降级。'
                    server.logger.info('[Updater] '+msg)
                    return 'skipped', msg

        # ---- 1) mod jar 是否需要更新（MD5 → 大小 → 时间）----
        if expected is not None and len(expected) >= 9:
            # 二次确认：远端信息在确认时已经取过，直接复用，不再发网络请求。
            # plan 结构：(key, desc, local_md5, local_size, remote_md5, remote_size,
            #             release, asset, tag)
            remote_md5 = expected[4]
            remote_size = expected[5]
            remote_ts = 0.0
            say("使用已确认的远端信息（比对 mod 内容）…")
        else:
            say("查询远端文件信息（比对 mod 内容）…")
            remote_ts, remote_size, remote_md5 = remote_info(
                cfg, asset.get("browser_download_url", ""))
        local_md5 = local_jar_md5(mods_dir, cfg["asset_pattern"])
        local_ts = newest_local_jar_time(mods_dir, cfg["asset_pattern"])
        local_size = local_jar_size(mods_dir, cfg["asset_pattern"])

        mod_need = None       # True / False / None(无法判断)
        mod_detail = ""
        if local_md5 and remote_md5:
            mod_need = local_md5 != remote_md5
            mod_detail = (f"内容{'不同' if mod_need else '一致'}"
                          f"（本地 {local_size} → 远端 {remote_size} 字节）")
        elif local_size > 0 and remote_size > 0:
            mod_need = local_size != remote_size
            mod_detail = f"大小{'不同' if mod_need else '一致'}（{local_size} → {remote_size} 字节）"
        elif remote_ts > 0 and local_ts > 0:
            mod_need = remote_ts > local_ts + 300
            mod_detail = (f"远端{'较新' if mod_need else '未更新'}"
                          f"（本地 {fmt_ts(local_ts)}，远端 {fmt_ts(remote_ts)}）")
        elif local_size <= 0:
            mod_need = True
            # 旧版本（≤1.0.3）jar 是旧命名格式，匹配不到新 pattern ——
            # 提示用户这是「命名升级」，装完新 jar 旧 jar 会被自动备份/清理。
            stale = [n for n in (os.listdir(mods_dir) if os.path.isdir(mods_dir) else [])
                     if n.lower().startswith("keleserverlink") and n.endswith(".jar")]
            if stale:
                mod_detail = (f"检测到旧命名格式的 jar（{stale[0]}），"
                              f"将安装新命名 jar 并自动备份旧版")
            else:
                mod_detail = "mods 目录里没有匹配的 jar"
        else:
            mod_detail = "远端信息缺失，无法判断 mod 是否需要更新"

        # ---- 2) 插件自身是否需要更新（独立于 mod）----
        say("查询 MCDR 插件的远端信息…")
        plugin_need, plugin_detail = _plugin_needs_update(server, cfg, tag)

        # ---- 3) 完全查不到远端 → 失败，绝不报"已是最新" ----
        if remote_md5 is None and remote_size <= 0 and remote_ts <= 0:
            msg = "查不到远端资产信息（网络超时 / 不可达），未做任何更改，也无需重启"
            server.logger.warning(f"[Updater] {msg}")
            return "failed", msg

        server.logger.info(f"[Updater] mod: {mod_detail}；插件: {plugin_detail}")

        any_need = (mod_need is True) or plugin_need
        if not any_need:
            if mod_need is None:
                msg = f"mod 状态无法确认（{mod_detail}），插件已是最新"
            else:
                msg = f"已是最新（{tag}）：mod 与插件内容均一致，无需重启"
            # 最终结论只由命令层回复一次。这里**不再重复打印结论**，
            # 否则控制台里同一句话会出现两遍（logger 一遍 + reply 一遍），
            # 看着很乱（真机反馈）。
            return "latest", msg

        what = []
        if mod_need is True:
            what.append("mod")
        if plugin_need:
            what.append("插件")
        desc = "、".join(what)

        # plan 里**缓存本次要装的目标**（release + asset + tag），
        # 这样 confirm 时可以直接下载，不必把整个查询流程重跑一遍 ——
        # 重跑一次要多花二十多秒（真机反馈：confirm 后又完整检查了一遍）。
        plan = (key, desc, local_md5, local_size, remote_md5, remote_size,
                release, asset, tag)
        if expected is not None and expected[:6] != plan[:6]:
            return 'changed', '本地文件或更新内容已变化，未安装。请重新发送 !!klsl update。'
        if preview and expected is None:
            current = '、'.join(os.path.basename(j) for j in installed_jars(mods_dir, cfg['asset_pattern'])) or '未检测到匹配的模组'
            msg = (f'测试版 {tag} · 尚未安装\n当前：{current}\n计划更新：{desc}。测试版可能不稳定，建议先备份。'
                   '\n安装后需重启；忽略本提示将保留当前版本。')
            if actor and auto:
                for user in list(_pending):
                    _waiting(user)
                token = _secrets.token_hex(4)
                _pending[actor] = (_now()+300, token, plan)
                return 'confirm', (f'检测到 {tag} 测试版，5 分钟内输入以下命令确认更新：\n'
                                   f'!!klsl confirm {token}')
            msg += '\n如需安装，请由管理员发送 !!klsl update 并二次确认。'
            return 'found', msg

        if not auto:
            msg = f"发现更新（{tag}）：{desc}；发送 !!klsl update 安装"
            return "found", msg

        # ---- 4) 真正安装 ----
        changed = []
        # 分开记录：mod jar 改了要重启服务器才生效；插件是热切换的，
        # **不需要重启**。混在一起报「重启后生效」会自相矛盾
        # （真机反馈：插件已热更新，却又说重启后生效）。
        mod_changed = False
        plugin_changed = False
        if mod_need is True:
            say(f"下载模组 {name}…")
            installed = install(server, cfg, asset, mods_dir, progress)
            server.logger.info(f"[Updater] mod 安装完成: {installed}")
            mod_changed = True
        if plugin_need:
            say("更新 MCDR 插件…")
            if _self_update_plugin(server, cfg, tag):
                plugin_changed = True
        if mod_changed:
            changed.append("mod")
        if plugin_changed:
            changed.append("插件")
        if changed:
            parts = []
            if mod_changed:
                parts.append("模组文件已写入，运行版本尚未切换")
            if plugin_changed:
                parts.append("MCDR 插件已热更新（无需重启）")
            if plugin_need and not plugin_changed:
                parts.append("MCDR 插件更新失败，请检查插件列表和日志")
            tail = "，请重启 Minecraft 服务器让模组生效。" if mod_changed else "。"
            msg = "已安装更新（" + "、".join(parts) + "）" + tail
            return "updated", msg
        return "failed", "更新流程执行了但文件未发生变化"
    except urllib.error.HTTPError as e:
        msg = (f"检查失败：HTTP {e.code}"
               + ("（API 限流，可填 github_token）" if e.code in (403, 429) else ""))
        server.logger.warning(f"[Updater] {msg}")
        return "failed", msg
    except TimeoutError as e:
        # 开服时限：安静跳过，不要刷一屏警告，更不要拖住开服。
        msg = f"检查超时，已跳过本次更新（不影响开服）: {e}"
        server.logger.warning(f"[Updater] {msg}")
        return "skipped", msg
    except Exception as e:
        msg = f"检查更新失败（不影响开服）: {e}"
        server.logger.warning(f"[Updater] {msg}")
        return "failed", msg


# --------------------------------------------------------------------------- #
# mod → MCDR 命令转发 + 结果回传 QQ 群
# --------------------------------------------------------------------------- #
_MARKER = re.compile(r"\[KELE_MCDR\]\s*(.+)")


# --------------------------------------------------------------------------- #
# kele's ServerLink 文件桥接（无端口，console 身份执行命令）
# --------------------------------------------------------------------------- #
_here = os.path.dirname(os.path.abspath(__file__))
_mcdr_root = os.path.dirname(os.path.dirname(_here))
# 桥接文件路径：在 on_load 里按 MCDR 的 working_directory 重算，
# 使其指向 mod 自己的 config 目录（<MCDR根>/<wd>/config/keleserverlink/）。
BRIDGE = os.path.join(_mcdr_root, "server", "config", "keleserverlink",
                      "mcdr_bridge.json")


def _calc_bridge_path(server):
    """按 working_directory 算桥接文件（与 mod 侧 config 目录一致）。"""
    global BRIDGE
    try:
        wd = server.get_mcdr_config().get("working_directory", "server")
    except Exception:
        wd = "server"
    BRIDGE = os.path.join(_mcdr_root, wd, "config", "keleserverlink",
                          "mcdr_bridge.json")
POLL = 0.3
VERSION = "1.2.1"

_hit_files = {}  # token -> list of reply lines (suppressed from console)

# worker 执行命令期间开的 stdout 捕获窗。on_info 收到服务器输出行时，
# 若窗口 active 就回传到桥接 replies（QB 等多行输出走 stdout，reply 拿不到）。
_capture = {"active": False, "token": None, "group": None, "lines": [], "until": 0.0}


class BridgeSource(PluginCommandSource):
    """继承官方 PluginCommandSource（高权限），覆盖 reply 捕获输出。"""

    def __init__(self, server, token):
        super().__init__(server)
        self.lines = []
        self.__token = token
        self.__server = server

    def reply(self, message, **kwargs):
        text = re.sub(r"§.", "", str(message))
        self.lines.append(text)
        # 攒进捕获窗（不逐行写文件）：多行命令一次性写，避免乱序/刷屏/丢行。
        # 窗口未开（如异步线程的延迟 reply）才直接落盘。
        if _capture.get("active") and _capture.get("token") == self.__token:
            if text:
                _capture["lines"].append(text)
        else:
            try:
                _append_final(self.__token, _capture.get("group", ""), text)
            except Exception:
                pass


def _append_final(token, group, text):
    """把一条完整 reply 写进桥接文件（带 wt 时间戳）。"""
    data = _read()
    replies = data.get("replies") or []
    replies.append({"group": group, "token": token, "text": text,
                    "wt": int(time.time() * 1000)})
    data["replies"] = replies
    _write(data)


def _read():
    try:
        if os.path.exists(BRIDGE):
            with open(BRIDGE, encoding="utf-8") as f:
                return json.load(f)
    except Exception:
        pass
    return {}


def _write(data):
    try:
        os.makedirs(os.path.dirname(BRIDGE), exist_ok=True)
        tmp = BRIDGE + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=1)
        os.replace(tmp, BRIDGE)
    except Exception:
        pass


def worker(server):
    seen = set()
    while True:
        try:
            data = _read()
            req = data.get("request")
            if req and isinstance(req, dict):
                cmd, token, group = req.get("cmd"), req.get("token"), req.get("group")
                if cmd and token and token not in seen:
                    seen.add(token)
                    if len(seen) > 200:
                        seen = set(list(seen)[-100:])
                    data["request"] = None
                    # **立即写回清空 request**：不写回的话，异常路径/回传 reply 的
                    # _read() 会从磁盘读回旧 request，MCDR 重启后 seen 清空 →
                    # 重复执行这条命令（如反复 !!klsl update）。
                    _write(data)
                    src = BridgeSource(server, token)
                    # 开 on_info 捕获窗（QB say 输出走 stdout）
                    lifecycle = bool(re.fullmatch(r"!!mcdr\s+server\s+(restart|stop)(?:\s+.*)?", cmd.strip(), re.I))
                    _capture.update(active=True, token=token, group=group, lifecycle=lifecycle,
                                    lines=[], until=time.time() + 3.0)
                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                    except Exception as e:
                        data2 = _read()
                        arr = data2.get("replies") or []
                        arr.append({"group": group, "token": token,
                                    "text": "执行失败: " + str(e)})
                        data2["replies"] = arr
                        _write(data2)
                    time.sleep(0.8)
                    _capture["active"] = False
                    # 捕获窗内攒的所有行，按到达顺序一次性写入一条 reply：
                    # mod 侧聚合后整批发一条 QQ 消息 → 顺序稳定、不刷屏。
                    lines = list(_capture.get("lines") or [])
                    # src.reply 与 stdout 可能双路捕获同一行（相邻出现），只去掉
                    # **连续重复**；不能按全局文本去重 —— 会吞掉命令输出里
                    # 合法的重复行（相同分隔线、相同提示等）。
                    ordered = []
                    for ln in lines:
                        if ordered and ordered[-1] == ln:
                            continue
                        ordered.append(ln)
                    # 补充：命令抛异常路径已单独写了一条，这里不重复
                    if ordered:
                        merged = "\n".join(ordered)
                        _append_final(token, group, merged)
                    else:
                        final = _read()
                        if not any(r.get("token") == token
                                   for r in (final.get("replies") or [])):
                            _append_final(token, group, "（命令已执行，无输出）")
        except Exception:
            pass
        time.sleep(POLL)

_KBridgeThread = None


def _start_bridge(server):
    """启动桥接线程并写握手。"""
    global _KBridgeThread
    # 握手：写 plugin_ready
    data = _read()
    data["plugin_ready"] = True
    data["plugin_version"] = VERSION
    data["bridge_from"] = "kele_mod_updater"
    _write(data)
    if _KBridgeThread is None:
        _KBridgeThread = threading.Thread(
            target=worker, args=(server,), daemon=True, name="KeleBridge")
        _KBridgeThread.start()
        server.logger.info("[KeleBridge] 文件桥接已加载（由 updater 插件提供，无端口）")


def on_info(server: PluginServerInterface, info):
    """两条职责：
    1. **捕获窗**（worker 执行 #mcdr 命令期间）：把服务器 stdout 行回传 QQ。
       QB 的 !!qb list 等多行输出走 stdout，BridgeSource.reply 只能拿到第一行，
       之前 worker 开了 _capture 却没人往里写 → 槽位只剩「【槽位信息】」标题。
    2. 旧的 [KELE_MCDR] 控制台标记转发（兼容旧路径）。
    """
    if info is None:
        return
    content = info.content or ""

    # ---- 1) 捕获窗：收集 stdout 行到桥接 replies ----
    if _capture.get("active") and not _capture.get("lifecycle") and not getattr(info, "is_user", False):
        text = re.sub(r"§.", "", content).strip()
        # 过滤噪音：空行、本插件自己的日志
        if text and "[KeleBridge]" not in text and "[Updater]" not in text:
            # 剥掉日志前缀，只留正文：
            #   [Server] [12:00:00] [Server thread/INFO]: 【槽位信息】
            #   → 【槽位信息】
            # 面板服可能多套一层 [Server]，_log_prefix 正则循环剥。
            _log_prefix = re.compile(
                r"^\[(?:Server|MCDR|\d{2}:\d{2}:\d{2}[^\]]*|"
                r"[A-Za-z]+ thread/[A-Z]+|minecraft/[A-Za-z]+)\]\s*")
            prev = None
            while prev != text:
                prev = text
                text = _log_prefix.sub("", text).strip()
            # 还残留「[时间] [线程/级别] [模块]:」形式的组合前缀（连同冒号）
            text = re.sub(r"^\[[^\]]+\]\s*\[[^\]]+\]\s*(?:\[[^\]]+\]\s*)?:\s*", "", text).strip()
            # 剥掉尾部模块名前缀，如 [qb]: / [minecraft/MinecraftServer]: 等
            text = re.sub(r"^\[[A-Za-z0-9_./-]+\]:\s*", "", text).strip()
            text = re.sub(r"^:\s*", "", text).strip()
            if text:
                # 攒进捕获窗，等命令结束后一次性写入（保持顺序、不刷屏）
                _capture["lines"].append(text)

    # ---- 2) [KELE_MCDR] 控制台标记转发 ----
    if getattr(info, "is_user", False):
        return
    m = _MARKER.search(content)
    if not m:
        return
    cmd = m.group(1).strip()
    if not cmd:
        return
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
    # 按实际 working_directory 算桥接文件路径（与 mod 的 config 目录一致）
    _calc_bridge_path(server)
    # 启动文件桥接（#mcdr 无端口通道）
    try:
        _start_bridge(server)
    except Exception as e:
        server.logger.warning(f"[KeleBridge] 桥接启动失败: {e}")
    cfg = load_config(server)
    server.logger.info(f"[Updater] 已加载，仓库={cfg['repo']}，自动更新={cfg['auto_update_on_start']}")

    def show_help(src):
        src.reply(
            "§6kele's Mod Updater§r\n"
            "§7!!klsl check§r  检查最新版本\n"
            "§7!!klsl update§r 检查最新版本，测试版需确认后才安装\n"
            "§7!!klsl confirm <编号>§r 确认本次测试版更新（5 分钟内）\n"
            "§7!!klsl cancel§r 取消我的待确认更新\n"
            "§7!!klsl status§r 当前安装与配置状态"
        )

    def actor_id(src):
        return 'player:'+src.player if src.is_player else 'console'

    def do_status(src):
        cfg2 = resolve_runtime_config(server, load_config(server))
        mods_dir = _mods_dir(server, cfg2["mods_dir"])
        jars = installed_jars(mods_dir, cfg2["asset_pattern"])
        lines = [f"§7仓库：§f{cfg2['repo']}",
                 f"§7mods 目录：§f{mods_dir}",
                 f"§7自动更新：§f{'开' if cfg2['auto_update_on_start'] else '关'}"]
        lines.append('§7自动检查：§f'+('含测试版（仅提醒）' if cfg2.get('include_prerelease') else '仅正式版'))
        lines.append('§7手动更新：§f含测试版（需确认）')
        if _update_lock.acquire(blocking=False):
            try:
                req = _waiting(actor_id(src))
                if req:
                    lines.append(f'§e待确认：{req[2][0][3]} · 剩余 {max(0,int(req[0]-_now()))} 秒\n!!klsl confirm {req[1]} 或 !!klsl cancel')
                else:
                    lines.append('§7没有待确认更新')
            finally:
                _update_lock.release()
        else:
            lines.append('§e更新任务执行中')
        if jars:
            for j in jars:
                lines.append(f"§7已安装：§f{os.path.basename(j)}")
        else:
            lines.append("§7已安装：§c无")
        src.reply("\n".join(lines))

    @new_thread("KeleCheck")
    def cmd_check(src):
        # **必须异步**：check_and_update 里有网络请求（urlopen），
        # 跑在 MCDR 同步命令线程会卡住 TaskExecutor（WatchDog 报警）。
        def progress(text):
            src.reply("§7… " + text)
        status, detail = check_and_update(server, load_config(server), auto=False,
                                          actor=actor_id(src), progress=progress)
        # 按真实状态回复 —— 不再无条件"检查完成/已是最新"。
        prefix = {"found": "§e发现更新", "updated": "§e发现更新",
                  "latest": "§a已是最新", "skipped": "§e已跳过", "busy": "§e请稍候", "failed": "§c检查失败"}.get(status, "§c检查失败")
        src.reply(f"{prefix}：{detail}")


    @new_thread("KeleUpdate")
    def cmd_update(src, code=None):
        # **必须异步**：网络下载可能几秒到几十秒，不能占 MCDR 同步线程。
        def progress(text):
            src.reply("§7… " + text)

        status, detail = check_and_update(server, load_config(server), auto=True,
                                          actor=actor_id(src), code=code, progress=progress)
        # **按真实状态回复**：失败 / 已是最新都说清楚"无需重启"，
        # 只有真的替换了文件才提示重启（用户反馈：原来失败也报"重启生效"）。
        if status == "updated":
            src.reply(f"§a已更新：{detail}")
        elif status == "latest":
            src.reply(f"§a{detail}")
        elif status in ('confirm', 'busy', 'changed', 'skipped'):
            src.reply('§e'+detail)
        elif status == "found":
            src.reply(f"§e发现更新但未安装：{detail}")
        else:
            src.reply(f"§c{detail}")


    def cancel(src):
        if not _update_lock.acquire(blocking=False):
            src.reply('更新任务正在执行，不能取消已开始的操作。')
            return
        try:
            actor = actor_id(src)
            active = _waiting(actor)
            _pending.pop(actor, None)
        finally:
            _update_lock.release()
        src.reply('已取消本次测试版更新，文件未更改。' if active else '没有待确认的更新。')

    from mcdreforged.api.all import Text as CommandText
    def admin(src):
        return src.has_permission(3)

    root = Literal("!!klsl").runs(show_help)
    root.then(Literal("check").runs(cmd_check))
    root.then(Literal('update').requires(admin).runs(lambda src: cmd_update(src)))
    root.then(Literal('confirm').requires(admin).runs(lambda src: src.reply('请复制更新提示中的完整命令，或发送 !!klsl status。')).then(
        CommandText('code').runs(lambda src, ctx: cmd_update(src, ctx['code']))))
    root.then(Literal('cancel').requires(admin).runs(cancel))
    root.then(Literal('status').requires(admin).runs(do_status))
    server.register_command(root)


def on_server_start_pre(server: PluginServerInterface):
    """服务端启动**前**检查并替换 —— 此刻 mods/ 还没被加载，替换安全。

    **按 MCDR 官方插件 Resources-Updater 的做法**：执行期间临时把
    ``watchdog_threshold`` 置 0，结束后恢复。

    原因：``server_start_pre`` 是 MCDR 2.14 引入的**阻塞型事件** —— 官方
    文档明确写着「MCDR 将等待所有派发的事件触发的回调函数运行完成，再继续
    运行下去」，也就是说这里本来就允许做耗时准备。watchdog 报
    「TaskExecutor 线程已经 10 秒没有响应了」只是误报。

    与此同时仍保留**总时限**（默认 8 秒）：watchdog 误报解决了，但不该让
    机房网络问题把开服无限期拖住 —— 超时就跳过更新，用现有版本开服。

    还有**实时进度**：每一步都打日志（识别版本 → 查询 → 比对 → 下载进度
    → 安装），用户不会以为卡死（真机反馈）。
    """
    global _startup_deadline
    cfg = load_config(server)
    if not cfg.get("auto_update_on_start"):
        return
    budget = float(cfg.get("startup_budget_seconds", STARTUP_BUDGET_SECONDS))
    _startup_deadline = _now() + budget
    _startup_aborted.clear()

    def progress(text):
        server.logger.info(f"[Updater] {text}")

    server.logger.info(f"[Updater] 开服前检查更新（最多 {budget:.0f} 秒，网络慢会自动跳过）")

    # **按 MCDR 官方插件的做法临时关掉 watchdog**（Resources-Updater 同款）：
    # server_start_pre 是**阻塞型事件**，设计上就允许插件在这里做耗时准备，
    # MCDR 会等回调跑完才继续。watchdog 看到「TaskExecutor 10 秒无响应」
    # 只是误报 —— 官方插件的处理是执行期间把 watchdog_threshold 置 0。
    #
    # 只做这一次更新尝试，异常也必须恢复阈值，否则 MCDR 会永久失去看门狗。
    config = None
    saved_threshold = None
    try:
        config = server._mcdr_server.config
        saved_threshold = config.watchdog_threshold
        config.watchdog_threshold = 0
    except Exception as e:
        server.logger.info(f"[Updater] 无法调整 watchdog 阈值（继续执行）: {e}")

    try:
        status, detail = check_and_update(server, cfg, auto=True, progress=progress)
        if status in ("failed", "skipped"):
            server.logger.warning(f"[Updater] {detail}")
        else:
            server.logger.info(f"[Updater] 开服前检查完成：{detail}")
    except Exception as e:
        server.logger.warning(f"[Updater] 开服检查异常，已跳过更新（不影响开服）: {e}")
    finally:
        if config is not None and saved_threshold is not None:
            try:
                config.watchdog_threshold = saved_threshold
            except Exception:
                pass
        _startup_deadline = 0.0
