# -*- coding: utf-8 -*-
"""清理 updater 插件里的回传文件代码 —— 现在用 ConsoleTee 通用捕获，不需要插件适配。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) import threading
t = t.replace("import json\nimport threading", "import json", 1)

# 2) check_and_update 签名恢复
t = t.replace("""def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool,
                     notify_group=None) -> None:""",
              "def check_and_update(server: PluginServerInterface, cfg: dict, auto: bool) -> None:", 1)

# 3) 删除所有 notify_group 块（多行 if + push_reply）
t = re.sub(r'\n\s*if notify_group:\n(?:\s+push_reply\([^\n]+\)\n)+', '\n', t)

# 4) 删除回传工具函数块（从 _pending_group 到第二个 @/on_info 前）
i = t.find("_pending_group = threading.local()")
if i > 0:
    # 找到 on_info 定义
    j = t.find("def on_info(server: PluginServerInterface, info):", i)
    if j > i:
        # 保留 on_info 开头注释块，只删工具函数
        # 回退到 MCDR 转发段的注释开头
        seg_start = t.rfind("# ---", 0, i)
        t = t[:i] + t[j:]
        print("  ok: removed reply utils")

# 5) on_info 里 pending 读取删掉
t = re.sub(r'\n\s*# mod 把发起群号写在 pending 里.*?_pending_group\.group = None\n',
           '\n', t, flags=re.S)

# 6) cmd_check / cmd_update 里的回传删掉
t = re.sub(r'\n\s*g = getattr\(_pending_group, "group", None\)', '', t)
t = re.sub(r'\n\s*if g:\n\s+push_reply\(server, g, [^\n]+\)', '\n', t)
t = re.sub(r'\n\s*if g:\n\s+push_reply\(server, g,\n\s+[^\n]+\)', '\n', t)
t = t.replace("check_and_update(server, load_config(server), auto=False, notify_group=g)",
              "check_and_update(server, load_config(server), auto=False)", 1)
t = t.replace("check_and_update(server, load_config(server), auto=True, notify_group=g)",
              "check_and_update(server, load_config(server), auto=True)", 1)

# 7) 残留 push_reply 调用（找不到函数定义就全删）
lines = [l for l in t.split("\n") if "push_reply" not in l and "notify_group" not in l
         and "_reply_file" not in l and "read_pending" not in l
         and "pop_pending" not in l and "_pending_group" not in l]
t = "\n".join(lines)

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
