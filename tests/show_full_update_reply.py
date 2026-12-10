import io
import re
import json
import sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
t = io.open(r"F:\vibe coding工程\gugubot-qq-ws\mock_test.log",
            encoding="utf-8", errors="replace").read()
# 找 already up to date 那行，从那往后读完整 JSON
i = t.find("already up to date")
j = t.find("\n", i)
line = t[i:j]
# 这行是日志前缀后的 params，前面找 ACTION send_group_msg
k = t.rfind("ACTION send_group_msg params=", 0, i)
full = t[k + len("ACTION send_group_msg params="):j]
try:
    d = json.loads(full)
    text = "".join(s["data"].get("text", "") for s in d.get("message", [])
                   if isinstance(s, dict) and s.get("type") == "text")
    print("=== FULL REPLY ===")
    print(text)
except Exception as e:
    print("parse fail", e)
    print(full[:2000])
