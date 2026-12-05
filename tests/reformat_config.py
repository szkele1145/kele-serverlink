# -*- coding: utf-8 -*-
"""重排配置模板：说明性注释块与配置项之间空行隔开，便于阅读。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
SRC = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

# ---------- 1) 从 java 提取当前模板 ----------
t = io.open(SRC, encoding="utf-8").read()
start = t.find("public static String defaultConfigYaml() {")
end = t.find("\n    }\n", start)
block = t[start:end]
lines = []
for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', block):
    raw = m.group(1)
    s = raw.replace('\\"', '"').replace("\\\\", "\\").replace("\\n", "\n").replace("\\t", "\t")
    lines.append(s)

# ---------- 2) 重排 ----------
def is_comment(s):
    return s.lstrip().startswith("#")

def is_blank(s):
    return s.strip() == ""

out = []
n = len(lines)
for i, line in enumerate(lines):
    prev = lines[i - 1] if i > 0 else ""
    nxt = lines[i + 1] if i + 1 < n else ""

    # 说明块开始（注释且上一行是配置/空）→ 前面空行
    if is_comment(line) and not is_comment(prev) and not is_blank(prev) and prev:
        if not is_blank(out[-1] if out else ""):
            out.append("")
    # 说明块结束（下一行不是注释且当前是注释）→ 后面空行
    if is_comment(line) and not is_comment(nxt) and not is_blank(nxt) and nxt:
        out.append(line)
        out.append("")
        continue
    out.append(line)

# 顶层 key（无缩进、非注释、非空）前空行
out2 = []
for line in out:
    if (line and not line[0].isspace() and not is_comment(line)
            and out2 and not is_blank(out2[-1])):
        out2.append("")
    out2.append(line)

# 压缩连续空行到最多 1 个
out3 = []
for line in out2:
    if is_blank(line) and out3 and is_blank(out3[-1]):
        continue
    out3.append(line)

# 去掉首尾多余空行
while out3 and is_blank(out3[0]):
    out3.pop(0)
while out3 and is_blank(out3[-1]):
    out3.pop()

text = "\n".join(out3) + "\n"
print("lines:", len(out3))

# ---------- 3) 写回 java（转义） ----------
def java_line(s):
    return '                "' + s.replace("\\", "\\\\").replace('"', '\\"') + '",'

body = "\n".join(java_line(s) for s in out3)
method = (
    "    /**\n"
    "     * 默认配置文本（懒人版：说明块与配置项用空行隔开，照抄改一行即可）。\n"
    "     *\n"
    "     * <p>段名 {@code Kele}。改动模板时**必须**同步 {@code ConfigChecker}\n"
    "     * 的校验项，否则会出现「模板里有、校验没有」或反之的不一致。\n"
    "     */\n"
    "    public static String defaultConfigYaml() {\n"
    "        return String.join(\"\\n\",\n"
    + body + "\n"
    "                \"\");\n"
    "    }\n"
)
doc = t.rfind("    /**", 0, start)
end2 = t.find("\n    }\n", start) + len("\n    }\n")
t2 = t[:doc] + method + t[end2:]
io.open(SRC, "w", encoding="utf-8", newline="\n").write(t2)
print("written back to YamlConfig.java")

# 顺便导出到桌面便于查看
io.open(r"C:\Users\一只屑\Desktop\keleserverlink-config.yml", "w",
        encoding="utf-8", newline="\r\n").write(text)
print("exported to Desktop")
