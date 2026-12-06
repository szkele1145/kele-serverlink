# -*- coding: utf-8 -*-
"""MCDR 插件：支持执行 #mcdr 转发的命令。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"

t = io.open(P, encoding="utf-8").read()
o = t

# 1) 配置默认项
old = '''    "github_token": "",
    "timeout_seconds": 30,
}'''
new = '''    "github_token": "",
    "timeout_seconds": 30,
    # mod 端 #mcdr 转发：允许执行的 MCDR 命令前缀；空列表 = 不限制
    "mcdr_command_allow": [],
}'''
if old in t:
    t = t.replace(old, new, 1)
    print("ok: config allow list")
else:
    print("!! MISS: config")

# 2) 模块级缓存 + on_info
old2 = '''# --------------------------------------------------------------------------- #
# MCDR 入口
# --------------------------------------------------------------------------- #
def on_load(server: PluginServerInterface, prev_module):'''
new2 = '''# --------------------------------------------------------------------------- #
# mod → MCDR 命令转发
# --------------------------------------------------------------------------- #
_MARKER = re.compile(r"\\[KELE_MCDR\\]\\s*(.+)")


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
def on_load(server: PluginServerInterface, prev_module):'''
if old2 in t:
    t = t.replace(old2, new2, 1)
    print("ok: on_info handler")
else:
    print("!! MISS: entry anchor")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
