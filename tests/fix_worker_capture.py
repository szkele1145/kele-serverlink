# -*- coding: utf-8 -*-
"""重写 worker：开 on_info 捕获窗 + reply 即时写回 + 收尾合并。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\tools\mcdr-updater\kele_mod_updater.py"
t = io.open(P, encoding="utf-8").read()
o = t

start = t.find("def worker(server):")
assert start > 0, "worker start"
end = t.find("\n\n_KBridgeThread = None", start)
assert end > start, "worker end"

new = '''def worker(server):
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
                    # 开 on_info 捕获窗（QB say 输出走 stdout）
                    _capture.update(active=True, token=token, group=group,
                                    lines=[], until=time.time() + 3.0)
                    try:
                        server._mcdr_server.command_manager.execute_command(cmd, src)
                    except Exception as e:
                        data2 = _read()
                        arr = data2.get("replies") or []
                        arr.append({"group": group, "token": token,
                                    "text": "执行失败: " + str(e)})
                        data2["replies"] = arr
                        _write(data2)
                    time.sleep(1.2)
                    _capture["active"] = False
                    # 如果完全没输出，补一条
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
                    _write(final)
        except Exception:
            pass
        time.sleep(POLL)'''

t = t[:start] + new + t[end:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("worker rewritten")

import py_compile
try:
    py_compile.compile(P, doraise=True)
    print("syntax OK")
except Exception as e:
    print("SYNTAX FAIL:", e)
