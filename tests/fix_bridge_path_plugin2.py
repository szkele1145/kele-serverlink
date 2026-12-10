# -*- coding: utf-8 -*-
"""BRIDGE 路径改为全局变量 + on_load 里按 server 的 working_directory 计算。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''_here = os.path.dirname(os.path.abspath(__file__))
_mcdr_root = os.path.dirname(os.path.dirname(_here))
# **桥接文件放在 mod 自己的 config 目录**（<MCDR根>/<working_directory>/config/keleserverlink/）
# —— 没装 MCDR 的服 mod 照常用自己的 config，不受影响。
# 插件侧要跟着 mod 走：先取 MCDR 的 working_directory（默认 server），
# 再拼 config/keleserverlink/mcdr_bridge.json。
try:
    _wd = server.get_mcdr_config().get("working_directory", "server") \\
        if "server" in dir() else "server"
except Exception:
    _wd = "server"
BRIDGE = os.path.join(_mcdr_root, _wd, "config", "keleserverlink", "mcdr_bridge.json")'''
new = '''_here = os.path.dirname(os.path.abspath(__file__))
_mcdr_root = os.path.dirname(os.path.dirname(_here))
# 桥接文件路径（在 on_load 里按实际 working_directory 重算）
BRIDGE = os.path.join(_mcdr_root, "server", "config", "keleserverlink",
                      "mcdr_bridge.json")


def _calc_bridge_path(server):
    """按 MCDR 的 working_directory 算桥接文件路径（mod 的 config 目录）。"""
    global BRIDGE
    try:
        wd = server.get_mcdr_config().get("working_directory", "server")
    except Exception:
        wd = "server"
    BRIDGE = os.path.join(_mcdr_root, wd, "config", "keleserverlink",
                          "mcdr_bridge.json")'''
assert old in t, "anchor"
t = t.replace(old, new, 1)

# on_load 里调 _calc_bridge_path
old2 = '''def on_load(server: PluginServerInterface, prev_module):
    # 启动文件桥接（#mcdr 无端口通道）
    try:
        _start_bridge(server)'''
new2 = '''def on_load(server: PluginServerInterface, prev_module):
    # 先按实际 working_directory 算桥接文件路径（mod 的 config 目录）
    _calc_bridge_path(server)
    # 启动文件桥接（#mcdr 无端口通道）
    try:
        _start_bridge(server)'''
assert old2 in t, "on_load anchor"
t = t.replace(old2, new2, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
