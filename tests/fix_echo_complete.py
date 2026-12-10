# -*- coding: utf-8 -*-
"""修回显不完整：BridgeSource.reply 每次直接写文件（不等命令结束）。

QB 的 !!qb list 用 @new_thread 异步输出，execute_command 返回时
reply 还没全部到达 → src.lines 只收集到部分（用户只看到「【槽位信息】」）。

修：reply() 里直接把这一行追加到文件的 replies（带 token + partial 标记），
mod 侧按 token 合并成一个完整消息发群。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

old = '''    def reply(self, message, **kwargs):
        text = re.sub(r"§.", "", str(message))
        self.lines.append(text)
        # 不重复打到控制台（避免刷屏），只写回文件给 mod
        _hit_files.setdefault(self.__token, []).append(text)'''
new = '''    def reply(self, message, **kwargs):
        text = re.sub(r"§.", "", str(message))
        self.lines.append(text)
        # **每次 reply 立即写回文件**：QB 等插件用 @new_thread 异步输出，
        # 等 execute_command 返回再一次性取 src.lines 只能拿到第一句
        # （真机只看到「【槽位信息】」）。带 token + partial 标记，
        # mod 侧按 token 合并成完整消息。
        try:
            _append_partial(self.__server, self.__token, text)
        except Exception:
            pass'''
assert old in t, "reply anchor"
t = t.replace(old, new, 1)

# BridgeSource 需要保存 server
old2 = '''    def __init__(self, server, token):
        super().__init__(server)
        self.lines = []
        self.__token = token'''
new2 = '''    def __init__(self, server, token):
        super().__init__(server)
        self.lines = []
        self.__token = token
        self.__server = server'''
assert old2 in t, "init anchor"
t = t.replace(old2, new2, 1)

# 加 _append_partial 工具（放 _read 前）
anchor = '''def _read():'''
helper = '''def _append_partial(server, token, text):
    """把一条 reply 立即追加到桥接文件（partial，等后续合并）。"""
    data = _read()
    replies = data.get("replies") or []
    replies.append({"group": "", "token": token, "text": text, "partial": True})
    data["replies"] = replies
    _write(data)


''' + anchor
assert anchor in t, "read anchor"
t = t.replace(anchor, helper, 1)

# worker：不再一次性 append result（避免重复），只在没收到任何 reply 时补一条
old3 = '''                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                        result = "\\n".join(src.lines) if src.lines else "（命令已执行，无输出）"
                    except Exception as e:
                        result = "执行失败: " + str(e)
                    replies = data.get("replies") or []
                    replies.append({"group": group, "token": token, "text": result})
                    data["replies"] = replies
                    _write(data)'''
new3 = '''                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                        # 等一小会让异步 reply 都写进文件
                        time.sleep(0.8)
                    except Exception as e:
                        data2 = _read()
                        arr = data2.get("replies") or []
                        arr.append({"group": group, "token": token,
                                    "text": "执行失败: " + str(e)})
                        data2["replies"] = arr
                        _write(data2)
                    # 如果完全没 reply（命令无输出），补一条带群号的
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
assert old3 in t, "worker anchor"
t = t.replace(old3, new3, 1)

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("plugin written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
