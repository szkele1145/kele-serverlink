# -*- coding: utf-8 -*-
"""UpdateChecker.Result 加 hasUpdate 字段，并让 #检查更新 按桥接连通性给引导。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws"

# ---------- 1) Result 加字段 ----------
P = BASE + r"\mod\src\main\java\com\kele\serverlink\system\UpdateChecker.java"
t = io.open(P, encoding="utf-8").read()
o = t

t = t.replace('''    public record Result(boolean ok, String message) {
    }''',
'''    /**
     * 检查结果。
     *
     * @param ok        检查是否成功（网络/API 层面）
     * @param hasUpdate 是否发现新版本
     */
    public record Result(boolean ok, boolean hasUpdate, String message) {
    }''', 1)
print("  ok: Result record")

# 所有 new Result(...) 加第二个参数
# 根据消息内容判断：含「已是最新」的 key → false，其余（发现更新）→ true
def fix_result(m):
    body = m.group(1)
    # 提取消息部分里的 Lang key
    keys = re.findall(r'Lang\.t\("([^"]+)"\)', body)
    no_update_keys = {"k.ed01ab702d", "k.d5880941dc", "k.715933b905"}
    has = not any(k in no_update_keys for k in keys)
    # body 形如 'false,\n msg' 或 'true, msg'
    return 'new Result(' + ('true' if 'true,' in body[:12] else 'false') + ', ' + ('true' if has else 'false') + ',' + body.split(',', 1)[1]

t = re.sub(r'new Result\(([\s\S]*?)\);', fix_result, t)

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: UpdateChecker written")
else:
    print("  NO CHANGE UpdateChecker")
