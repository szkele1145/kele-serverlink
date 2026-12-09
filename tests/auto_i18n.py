# -*- coding: utf-8 -*-
"""自动国际化：把中文字符串字面量替换为 Lang.t("auto.xxxx") 调用。

流程：
1) 扫描所有 .java，找出字符串字面量里含中文的
2) 为每条生成稳定的 key（文件+行号+内容哈希）
3) 替换成 Lang.t("k.<hash>")
4) 把 (key, 原文) 收集起来，输出待翻译清单
"""
import io
import json
import os
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
ROOT = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

# 字符串字面量（含转义）
STR = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
ZH = re.compile(r"[\u4e00-\u9fff]")
# 明显是日志/异常/内部标记的，排除
LOG_MARKERS = ("[Kele]", "[QQ", "[OneBot", "[WS", "[KeleServerLink", "[Announce",
               "[向导]", "[绑定]", "[违禁词]", "[关键词]", "[待办]", "[投票]", "[存储]",
               "[群名]", "[ID映射]", "[统计]", "[本地化]", "[直链]", "[内置转接器]",
               "[广播]", "[告警]", "[规范]", "[切换]", "[白名单]", "[校验]", "[启动指令]")
# 这些字符串是 YAML 模板 / 正则 / 路径，不该翻译
SKIP_CONTENT = (".yml", ".json", "config/", "META-INF")

manifest = {}
by_key = {}


def key_for(relpath, text):
    import hashlib
    h = hashlib.md5((relpath + "|" + text).encode("utf-8")).hexdigest()[:10]
    return "k." + h


def process(path):
    rel = os.path.relpath(path, ROOT).replace("\\", "/")
    if any(s in rel for s in SKIP_CONTENT):
        return 0
    t = io.open(path, encoding="utf-8").read()
    lines = t.split("\n")
    out = []
    count = 0
    for i, line in enumerate(lines):
        # 跳过注释行与日志行
        st = line.strip()
        if st.startswith("//") or st.startswith("*") or st.startswith("/*"):
            out.append(line)
            continue
        if any(m in line for m in LOG_MARKERS):
            out.append(line)
            continue

        def repl(m):
            nonlocal count
            raw = m.group(1)
            if not ZH.search(raw):
                return m.group(0)
            # 已是 Lang.t 调用？跳过
            if "Lang.t(" in line[max(0, m.start() - 12):m.start()]:
                return m.group(0)
            k = key_for(rel, raw)
            manifest[k] = raw
            by_key[k] = raw
            count += 1
            return 'Lang.t("%s")' % k

        newline = STR.sub(repl, line)
        out.append(newline)
    if count:
        io.open(path, "w", encoding="utf-8", newline="\n").write("\n".join(out))
    return count


total = 0
files = []
for dirpath, _, fs in os.walk(ROOT):
    for fn in fs:
        if fn.endswith(".java"):
            p = os.path.join(dirpath, fn)
            n = process(p)
            if n:
                total += n
                files.append((os.path.relpath(p, ROOT), n))

print("=== 处理结果 ===")
for f, n in sorted(files, key=lambda x: -x[1]):
    print(f"  {n:4d}  {f}")
print("总计替换:", total, "条")

io.open(r"F:\vibe coding工程\gugubot-qq-ws\tests\_i18n_manifest.json", "w",
        encoding="utf-8", newline="\n").write(
    json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True))
print("manifest 写入 tests/_i18n_manifest.json")
