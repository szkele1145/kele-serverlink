# -*- coding: utf-8 -*-
"""审计：配置默认值里定义的键 vs mod 代码里实际读取的键。

用途：找出「配置里声明了但代码从未读取」的键 —— 用户改了不生效，
属于功能性缺陷（旧插件能用的开关，mod 里失效）。
"""
import io
import re
import sys
import glob

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

REPO = r"F:\vibe coding工程\gugubot-qq-ws"

# 1) 从 YamlConfig.defaultConfigYaml() 的字符串里提取所有键路径
src = io.open(f"{REPO}/guguchat-mod/src/main/java/com/gugubot/kele/config/YamlConfig.java",
              encoding="utf-8").read()
m = re.search(r'return String\.join\("\\n",(.*?)\);', src, re.S)
body = m.group(1) if m else ""
lines = re.findall(r'"([^"]*)"', body)

# 解析 yaml 缩进结构
stack = []  # (indent, key)
keys = []
for raw in lines:
    if not raw.strip() or raw.strip().startswith("#"):
        continue
    indent = len(raw) - len(raw.lstrip())
    text = raw.strip()
    if ":" not in text:
        continue
    key = text.split(":", 1)[0].strip()
    while stack and stack[-1][0] >= indent:
        stack.pop()
    path = ".".join([k for _, k in stack] + [key])
    keys.append(path)
    stack.append((indent, key))

# 2) 收集代码里所有读取的路径
used = set()
for f in glob.glob(f"{REPO}/guguchat-mod/src/main/java/**/*.java", recursive=True):
    t = io.open(f, encoding="utf-8", errors="replace").read()
    # getString("a.b.c", ...) / getBoolean("...") / getIdList("...") / getMap("...")
    for mm in re.finditer(r'get(?:String|Int|Long|Double|Boolean|IdList|StringList|Map|Raw)\(\s*"([^"]+)"', t):
        used.add(mm.group(1))
    # 多行写法：getKeys / getString 跨行 —— 抓所有形如 "connector. ..." 的连续点路径字符串
    for mm in re.finditer(r'"((?:connector|system|GUGUBot|style)[\w.]*)"', t):
        used.add(mm.group(1))

print("=== 配置里声明、但代码从未读取的键（用户改了不生效）===")
missing = []
for k in keys:
    if k in used:
        continue
    # 父级读取也算（如 reading "system.vote" 不算覆盖子键，但 getMap 可能整体取）——
    # 这里只精确匹配，父级读取单独提示
    if any(k.startswith(u + ".") for u in used):
        continue
    missing.append(k)
for k in missing:
    print("  ", k)
print(f"\n共 {len(missing)} 项未使用 / 声明 {len(keys)} 项 / 代码读取 {len(used)} 项")
