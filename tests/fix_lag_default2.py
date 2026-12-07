# -*- coding: utf-8 -*-
"""卡顿告警：默认开启（纯内存，不写 config.yml 以免抹掉用户注释）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"

P = R + r"\system\Announcer.java"
t = io.open(P, encoding="utf-8").read()

# 1) 去掉之前误加的 ensureLagAlertSection 调用
t = t.replace("        ensureLagAlertSection();\n", "", 1)

# 2) 删掉误加的方法体（如果存在）
if "private void ensureLagAlertSection()" in t:
    i = t.find("private void ensureLagAlertSection()")
    # 往前找 javadoc
    doc = t.rfind("    /**", 0, i)
    start = doc if doc > 0 else i
    # 找方法结束
    depth = 0
    j = t.find("{", i)
    k = j
    while k < len(t) and depth >= 0:
        if t[k] == "{":
            depth += 1
        elif t[k] == "}":
            depth -= 1
        k += 1
    t = t[:start] + t[k + 1:]
    print("removed ensureLagAlertSection")

# 3) 核心：enable 判断改为「配置里没这个键 → 默认开启」
old = '''        // **默认开启**：用户反馈「TPS 警告不生效」——原来默认 false，
        // 而且用户已有配置文件里写的就是 false，改代码默认值对他无效。
        // 现在：配置里没写才用默认 true；显式写了 false 仍然尊重。
        if (!config.getBoolean("system.lag_alert.enable", true)) {
            return;
        }'''
new = '''        // **默认开启**（用户反馈「TPS 警告不生效」）：
        //   - 原来默认 false → 绝大多数用户根本没开过
        //   - 且判断用 getBoolean(path, false)：配置里显式写 enable: false
        //     和「根本没这个键」是**同一个结果**，无法区分
        // 现在改成：
        //   - 配置里**没有** enable 键 → 默认开启
        //   - 配置里写了 enable: true  → 开启
        //   - 配置里写了 enable: false → 尊重用户（他主动关的）
        // 纯内存生效，不写 config.yml（save() 会用 MiniYaml 重写整个文件、
        // 抹掉用户手写的注释）。
        if (!config.contains("system.lag_alert.enable")) {
            // 缺省 → 开启
        } else if (!config.getBoolean("system.lag_alert.enable", true)) {
            return;
        }'''
if old in t:
    t = t.replace(old, new, 1)
    print("ok: enable logic")
else:
    print("MISS enable logic")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written")
