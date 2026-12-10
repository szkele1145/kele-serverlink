# -*- coding: utf-8 -*-
"""修复 updater 卡住 MCDR TaskExecutor（WatchDog 警告）。

cmd_check / cmd_update 里的 check_and_update() 有网络请求（urlopen），
跑在 MCDR 同步命令线程 → 卡住 TaskExecutor 10 秒触发 WatchDog。

修复：用 @new_thread 把两个回调丢到独立线程；桥接的 worker 调
execute_command 时也会走 new_thread 包装，不阻塞。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

# 1) cmd_check / cmd_update 加 @new_thread
old = '''    def cmd_check(src):
        check_and_update(server, load_config(server), auto=False)
        src.reply("§a检查完成（详见控制台日志）")'''
new = '''    @new_thread("KeleCheck")
    def cmd_check(src):
        # **必须异步**：check_and_update 里有网络请求（urlopen），
        # 跑在 MCDR 同步命令线程会卡住 TaskExecutor（WatchDog 报警）。
        check_and_update(server, load_config(server), auto=False)
        src.reply("§a检查完成（详见控制台日志）")'''
if old in t:
    t = t.replace(old, new, 1)
    print("  ok: cmd_check async")
else:
    print("  MISS cmd_check")

old2 = '''    def cmd_update(src):

        src.reply("§e开始下载最新版本…")
        check_and_update(server, load_config(server), auto=True)
        src.reply("§a完成，§l重启服务器§r§a后生效")'''
new2 = '''    @new_thread("KeleUpdate")
    def cmd_update(src):
        # **必须异步**：网络下载可能几秒到几十秒，不能占 MCDR 同步线程。
        src.reply("§e开始下载最新版本…")
        check_and_update(server, load_config(server), auto=True)
        src.reply("§a完成，§l重启服务器§r§a后生效")'''
if old2 in t:
    t = t.replace(old2, new2, 1)
    print("  ok: cmd_update async")
else:
    print("  MISS cmd_update")

# 2) remote_info 的 timeout 缩短（默认配置里可能 10s，watchdog 阈值也是 10s）
#    看 DEFAULT_CONFIG
i = t.find("timeout_seconds")
if i > 0:
    print("  config timeout line:", t[i:i+80].replace("\n", " "))

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
