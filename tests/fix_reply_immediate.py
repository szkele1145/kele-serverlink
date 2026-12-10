# -*- coding: utf-8 -*-
"""BridgeSource.reply 每次立即写回文件（reply 通道兜底）。"""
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
        # 每次 reply 立即写回文件（异步 reply 不等命令结束）
        try:
            _append_partial(self.__server, self.__token, text)
        except Exception:
            pass'''
assert old in t, "reply anchor"
t = t.replace(old, new, 1)

# init 保存 server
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

# _append_partial 工具
anchor = '''def _read():'''
helper = '''def _append_partial(server, token, text):
    data = _read()
    replies = data.get("replies") or []
    replies.append({"group": "", "token": token, "text": text, "partial": True})
    data["replies"] = replies
    _write(data)


''' + anchor
assert anchor in t, "read anchor"
t = t.replace(anchor, helper, 1)

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
