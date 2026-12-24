# -*- coding: utf-8 -*-
"""把 common26/ 的 TG/DC 配置模板段同步到 common/ 的 YamlConfig。"""
import re

BASE = r'F:\vibe coding工程\gugubot-qq-ws'
SRC = BASE + r'\common26\src\main\java\com\kele\serverlink\config\YamlConfig.java'
DST = BASE + r'\common\src\main\java\com\kele\serverlink\config\YamlConfig.java'

with open(SRC, encoding='utf-8') as f:
    src = f.read()
with open(DST, encoding='utf-8') as f:
    dst = f.read()

# 抽出 common26 里的 TG/DC 段（从 Telegram 注释行到 "  minecraft:" 段结束前）
start_marker = '                "  # ---- Telegram（v1.0.4 新增，可与 QQ 同时开）----",'
i = src.find(start_marker)
if i < 0:
    raise SystemExit('source segment not found')
# 段尾 = 下一个 "connector:" 顶层键（本例是空行 + 后续段）
end_marker = '                "",\n'
j = src.find(end_marker, i)
if j < 0:
    raise SystemExit('end marker not found')
seg = src[i:j] + end_marker

# 目标文件：插到 minecraft 段之后（同样以空行结尾处）
m_marker = '                "  minecraft:",'
mi = dst.find(m_marker)
if mi < 0:
    raise SystemExit('target minecraft marker not found')
# 找到 minecraft 段之后的第一个空行串
mj = dst.find(end_marker, mi)
if mj < 0:
    raise SystemExit('target end marker not found')
if '"  # ---- Telegram（v1.0.4 新增' in dst:
    print('already present in common/')
else:
    dst = dst[:mj + len(end_marker)] + seg + dst[mj + len(end_marker):]
    with open(DST, 'w', encoding='utf-8', newline='\n') as f:
        f.write(dst)
    print('inserted TG/DC config template into common/')

# 版本号统一升到 1.0.4
for path in [DST,
             BASE + r'\common\src\main\java\com\kele\serverlink\command\CommandSystem.java',
             SRC,
             BASE + r'\common26\src\main\java\com\kele\serverlink\command\CommandSystem.java']:
    with open(path, encoding='utf-8') as f:
        c = f.read()
    n = c.replace('VERSION = "1.0.3"', 'VERSION = "1.0.4"')
    if n != c:
        with open(path, 'w', encoding='utf-8', newline='\n') as f:
            f.write(n)
        print('version bumped:', path.split('\\')[-3], path.split('\\')[-1])
print('done')
