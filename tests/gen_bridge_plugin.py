# -*- coding: utf-8 -*-
"""独立桥接插件源码生成器（打包成 kele_bridge.mcdr 分发）。

设计（用户方案）：
- 不占用端口：mod ↔ 插件通过文件通信
- 文件握手：插件启动时写 handshake，mod 检测它判断连通性
- mod 写 request {cmd, group, token} → 插件用 execute_command（console 身份）执行
- 插件捕获 reply → 写 replies [{group, token, text}] → mod 轮询发群
- 无人在线也能执行（console command source，不是 player）
"""
import io
import os
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
OUT = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-bridge"

PY = r'''# -*- coding: utf-8 -*-
"""kele_bridge —— kele's ServerLink 的 MCDR 桥接插件（无端口，文件通信）。

安装：把 kele_bridge.py 放进 MCDR 的 plugins/ 目录，重启 MCDR。
不需要任何配置，不占用端口。

通信文件：<mcdr根>/config/keleserverlink/mcdr_bridge.json
  plugin_ready: true          ← 插件写（握手）
  plugin_version: "1.0"       ← 插件写
  request: {cmd, group, token}← mod 写
  replies: [{group, token, text}] ← 插件写，mod 读走清空
"""
import os
import json
import re
import threading
import time

from mcdreforged.api.all import *
from mcdreforged.command.command_source import PluginCommandSource

# 定位 MCDR 根目录：plugins/kele_bridge.py → 上两级
_here = os.path.dirname(os.path.abspath(__file__))
_mcdr_root = os.path.dirname(os.path.dirname(_here))
BRIDGE = os.path.join(_mcdr_root, "config", "keleserverlink", "mcdr_bridge.json")
POLL = 0.3
VERSION = "1.0"

_hit_files = {}  # token -> list of reply lines (suppressed from console)


class BridgeSource(PluginCommandSource):
    """继承官方 PluginCommandSource（高权限），覆盖 reply 捕获输出。"""

    def __init__(self, server, token):
        super().__init__(server)
        self.lines = []
        self.__token = token

    def reply(self, message, **kwargs):
        text = re.sub(r"§.", "", str(message))
        self.lines.append(text)
        # 不重复打到控制台（避免刷屏），只写回文件给 mod
        _hit_files.setdefault(self.__token, []).append(text)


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
                    src = BridgeSource(server, token)
                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                        result = "\n".join(src.lines) if src.lines else "（命令已执行，无输出）"
                    except Exception as e:
                        result = "执行失败: " + str(e)
                    replies = data.get("replies") or []
                    replies.append({"group": group, "token": token, "text": result})
                    data["replies"] = replies
                    _write(data)
        except Exception:
            pass
        time.sleep(POLL)


def on_load(server, prev):
    # 握手：写 plugin_ready，mod 检测它判断插件是否连通
    data = _read()
    data["plugin_ready"] = True
    data["plugin_version"] = VERSION
    _write(data)
    t = threading.Thread(target=worker, args=(server,), daemon=True)
    t.start()
    server.logger.info("[KeleBridge] v" + VERSION + " 已加载（无端口文件桥接）")


def on_unload(server):
    data = _read()
    data["plugin_ready"] = False
    _write(data)
'''

os.makedirs(OUT, exist_ok=True)
p = os.path.join(OUT, "kele_bridge.py")
io.open(p, "w", encoding="utf-8", newline="\n").write(PY)
print("wrote", p, len(PY), "bytes")

# 语法检查
import py_compile
try:
    py_compile.compile(p, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)

# 打包 .mcdr
import zipfile
mcdr = os.path.join(OUT, "kele_bridge.mcdr")
with zipfile.ZipFile(mcdr, "w", zipfile.ZIP_DEFLATED) as z:
    z.write(p, "kele_bridge.py")
print("packaged", mcdr, os.path.getsize(mcdr), "bytes")
