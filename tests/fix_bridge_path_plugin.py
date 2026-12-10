# -*- coding: utf-8 -*-
"""插件桥接文件路径改为 <MCDR根>/<working_directory>/config/keleserverlink/mcdr_bridge.json。

即 mod 的 config 目录（server/config/keleserverlink/）—— 没装 MCDR 的服
mod 照常用自己的 config，不受影响；装了 MCDR 的服插件去那个目录找桥接文件。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''_here = os.path.dirname(os.path.abspath(__file__))
_mcdr_root = os.path.dirname(os.path.dirname(_here))
BRIDGE = os.path.join(_mcdr_root, "config", "keleserverlink", "mcdr_bridge.json")'''
new = '''_here = os.path.dirname(os.path.abspath(__file__))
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
assert old in t, "BRIDGE anchor"
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
