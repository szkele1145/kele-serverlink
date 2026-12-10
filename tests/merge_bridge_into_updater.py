# -*- coding: utf-8 -*-
"""把文件桥接合并进 updater 插件（kele_mod_updater.py）。

- 不占用端口，文件通信
- on_load 写握手 plugin_ready=true
- 后台线程轮询 request → execute_command（console 身份）→ 写 replies
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) import threading
if "import threading" not in t:
    t = t.replace("import shutil", "import shutil\nimport threading", 1)
    print("  ok: import threading")

# 2) 从 mcdr-bridge/kele_bridge.py 提取核心代码（去掉 on_load/on_unload 和文档头）
bridge_src = io.open(
    r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-bridge\kele_bridge.py",
    encoding="utf-8").read()

# 提取 BridgeSource 类 + worker 函数 + 文件工具（从 class BridgeSource 到 def on_load 之前）
i = bridge_src.find("class BridgeSource")
j = bridge_src.find("def on_load(", i)
core = bridge_src[i:j]
# 需要 _read/_write/BRIDGE/POLL/VERSION 定义（在 class 之前）
k = bridge_src.find("_here = os.path.dirname")
pre = bridge_src[k:i]
core = pre + core

# 改 BRIDGE 路径：updater 插件也在 plugins/ 下，路径计算一样
# 插入 updater 的 on_info 之前（文件顶部工具区后）
anchor = """def on_info(server: PluginServerInterface, info):"""
if anchor in t:
    # 加桥接文件工具（放在 on_info 前）
    block = '''
# --------------------------------------------------------------------------- #
# kele's ServerLink 文件桥接（无端口，console 身份执行命令）
# --------------------------------------------------------------------------- #
''' + core + '''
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


''' + anchor
    t = t.replace(anchor, block, 1)
    print("  ok: bridge core inserted")

# 3) on_load 里调 _start_bridge
old_load = '''def on_load(server: PluginServerInterface, prev_module):
    cfg = load_config(server)'''
new_load = '''def on_load(server: PluginServerInterface, prev_module):
    # 启动文件桥接（#mcdr 无端口通道）
    try:
        _start_bridge(server)
    except Exception as e:
        server.logger.warning(f"[KeleBridge] 桥接启动失败: {e}")
    cfg = load_config(server)'''
if old_load in t:
    t = t.replace(old_load, new_load, 1)
    print("  ok: on_load starts bridge")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")

# 语法检查
import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
