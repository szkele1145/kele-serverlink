# -*- coding: utf-8 -*-
"""MCDR 插件：改用网页重定向取最新版本（绕开 GitHub API 403）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) 默认配置：版本号模板 + 优先网页
old_cfg = '''    "repo": "szkele1145/kele-serverlink",
    "asset_pattern": r"keleserverlink-.*-neoforge-.*\\.jar",'''
new_cfg = '''    "repo": "szkele1145/kele-serverlink",
    "minecraft_version": "1.21.1",
    "prefer_web": True,
    "asset_pattern": r"keleserverlink-.*-neoforge-.*\\.jar",'''
if old_cfg in t:
    t = t.replace(old_cfg, new_cfg, 1)
    print("ok: config defaults")
else:
    print("!! MISS: config defaults")

# 2) 新增网页重定向取 tag + 按规则构造 asset；fetch_release 改为优先网页
old_fetch = '''def fetch_release(cfg: dict) -> dict:
    """取最新的 Release（或预发布）。网络/JSON 异常向上抛，由调用方兜底。"""
    repo = cfg["repo"]'''
new_fetch = '''def fetch_latest_tag_via_web(cfg: dict):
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
            print(f"[Updater] web latest failed: {e!r}")'''
if old_fetch in t:
    t = t.replace(old_fetch, new_fetch, 1)
    print("ok: fetch_release web-first")
else:
    print("!! MISS: fetch_release")

# 3) pick_asset 要容忍「网页模式的 asset 来自 tag 拼接」（没有 assets 数组）
old_pick = '''def pick_asset(release: dict, pattern: str):
    """从 assets 里挑出符合模式、且不是 sources/javadoc 的 jar。"""
    rx = re.compile(pattern)'''
new_pick = '''def pick_asset(release: dict, pattern: str):
    """从 assets 里挑出符合模式、且不是 sources/javadoc 的 jar。

    网页重定向模式没有 assets 数组 —— 那种情况下 fetch_release 已经按
    文件名规则拼好了 name/browser_download_url，这里直接校验模式即可。
    """
    if not release.get("assets") and release.get("browser_download_url"):
        name = release.get("name", "")
        if name.endswith(".jar") and re.search(pattern, name):
            return release
        return None
    rx = re.compile(pattern)'''
if old_pick in t:
    t = t.replace(old_pick, new_pick, 1)
    print("ok: pick_asset web-aware")
else:
    print("!! MISS: pick_asset")

# 4) 403 提示文案更新（说明已优先网页，仍失败才提示 token）
old_hint = '''    except urllib.error.HTTPError as e:
        server.logger.warning(f"[Updater] GitHub API 失败: HTTP {e.code}（可能是限流，可填 github_token）")'''
new_hint = '''    except urllib.error.HTTPError as e:
        server.logger.warning(
            f"[Updater] 检查失败: HTTP {e.code}"
            + ("（API 限流：可填 github_token，或检查网络能否访问 github.com）"
               if e.code in (403, 429) else ""))'''
if old_hint in t:
    t = t.replace(old_hint, new_hint, 1)
    print("ok: 403 hint")
else:
    print("!! FAIL hint")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
