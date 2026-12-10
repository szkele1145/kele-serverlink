# -*- coding: utf-8 -*-
"""插件 on_info 捕获服务器输出（QB 的 say 走这里），写回桥接文件。

MCDR 的 on_info 能看到服务器 stdout 的每一行 —— QB 用 say 输出的
槽位列表会经过这里，这是唯一可靠的捕获点。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

# 全局捕获状态（放在 _hit_files 附近）
old_state = '''_hit_files = {}  # token -> list of reply lines (suppressed from console)'''
new_state = '''_hit_files = {}  # token -> list of reply lines (suppressed from console)
# on_info 捕获状态：桥接命令执行期间，服务器 stdout 的每一行都在这里
_capture = {"active": False, "token": "", "group": "", "lines": [], "until": 0.0}'''
assert old_state in t, "state anchor"
t = t.replace(old_state, new_state, 1)
print("  ok: capture state")

# on_info 开头加捕获逻辑（在 is_user 检查后）
old_info = '''    if info is None or getattr(info, "is_user", False):
        return
    m = _MARKER.search(info.content or "")'''
new_info = '''    if info is None or getattr(info, "is_user", False):
        return
    # **捕获服务器输出**（QB 等插件用 say 输出，走 stdout，不经过 reply）
    cap = _capture
    if cap.get("active") and time.time() < cap.get("until", 0):
        text = (info.content or "").strip()
        # 过滤噪音
        if text and "KeleServerLink" not in text and "[KeleBridge]" not in text:
            cap["lines"].append(text)
            # 每次捕获都写回文件（mod 边读边合并）
            try:
                data = _read()
                replies = data.get("replies") or []
                replies.append({"group": cap.get("group", ""),
                                "token": cap.get("token", ""),
                                "text": text, "partial": True})
                data["replies"] = replies
                _write(data)
            except Exception:
                pass
    m = _MARKER.search(info.content or "")'''
assert old_info in t, "on_info anchor"
t = t.replace(old_info, new_info, 1)
print("  ok: on_info capture")

# worker 里执行命令前开启捕获，执行后关闭
old_worker = '''                    src = BridgeSource(server, token)
                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                        # 等一小会让异步 reply 都写进文件
                        time.sleep(0.8)'''
new_worker = '''                    src = BridgeSource(server, token)
                    # 开启 on_info 捕获窗（QB say 输出走 stdout）
                    _capture.update(active=True, token=token, group=group,
                                    lines=[], until=time.time() + 2.5)
                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                        time.sleep(1.0)'''
assert old_worker in t, "worker anchor"
t = t.replace(old_worker, new_worker, 1)
print("  ok: worker start capture")

# worker 收尾：关捕获 + 如果 on_info/reply 都没内容则补一条
old_end = '''                    # 如果完全没 reply（命令无输出），补一条带群号的
                    final = _read()
                    arr = final.get("replies") or []
                    if not any(r.get("token") == token for r in arr):
                        arr.append({"group": group, "token": token,
                                    "text": "（命令已执行，无输出）"})
                    else:
                        # 给所有该 token 的 partial 补上 group（mod 要发到哪个群）
                        for r in arr:
                            if r.get("token") == token:
                                r["group"] = group
                    final["replies"] = arr
                    _write(final)'''
new_end = '''                    # 关闭捕获
                    _capture["active"] = False
                    # 如果完全没输出，补一条带群号的
                    final = _read()
                    arr = final.get("replies") or []
                    if not any(r.get("token") == token for r in arr):
                        arr.append({"group": group, "token": token,
                                    "text": "（命令已执行，无输出）"})
                    else:
                        for r in arr:
                            if r.get("token") == token:
                                r["group"] = group
                    final["replies"] = arr
                    _write(final)'''
assert old_end in t, "worker end anchor"
t = t.replace(old_end, new_end, 1)
print("  ok: worker end capture")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
