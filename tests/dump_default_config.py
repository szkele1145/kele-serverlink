# -*- coding: utf-8 -*-
"""从 YamlConfig.defaultConfigYaml() 提取默认配置文本，输出到桌面。"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")

SRC = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"
OUT = r"C:\Users\一只屑\Desktop\keleserverlink-config.yml"

t = io.open(SRC, encoding="utf-8").read()
start = t.find("public static String defaultConfigYaml() {")
if start < 0:
    print("method not found")
    raise SystemExit(1)
end = t.find("\n    }\n", start)
block = t[start:end]

# 提取 Java 字符串字面量（处理转义）
lines = []
for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', block):
    raw = m.group(1)
    # 反转义
    s = raw.replace('\\"', '"').replace("\\\\", "\\").replace("\\n", "\n").replace("\\t", "\t")
    lines.append(s)

text = "\n".join(lines)
io.open(OUT, "w", encoding="utf-8", newline="\r\n").write(text)
print("written:", OUT)
print("lines:", len(lines), "| chars:", len(text))
