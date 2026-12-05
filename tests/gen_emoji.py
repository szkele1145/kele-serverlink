# -*- coding: utf-8 -*-
"""从原版 qq_emoji_map.py 自动生成 QQEmoji.java，并接入控制台回显。"""
import io
import re
import subprocess
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
REPO = r"F:\vibe coding工程\gugubot-qq-ws"

# ---------- 1) 解析原版表情表 ----------
r = subprocess.run(["git", "show", "441dd1f:plugin/gugubot/constant/qq_emoji_map.py"],
                   capture_output=True, cwd=REPO)
src = r.stdout.decode("utf-8", "replace")
pairs = re.findall(r'"(\d+)"\s*:\s*"([^"]+)"', src)
print("emoji entries:", len(pairs))

# ---------- 2) 生成 Java ----------
lines = []
lines.append("package com.kele.serverlink.util;")
lines.append("")
lines.append("import java.util.Map;")
lines.append("")
lines.append("/**")
lines.append(" * QQ 表情码 → 中文描述（原版 {@code qq_emoji_map.py} 的等价实现）。")
lines.append(" *")
lines.append(" * <p>QQ 表情是**图片**（CQ face 段只带数字 id），游戏聊天框显示不了；")
lines.append(" * 转成文字描述（如 {@code [得意]}）才能让游戏内玩家看懂发了什么表情。")
lines.append(" * 表由原版数据自动生成，id → 描述保持一一对应。")
lines.append(" */")
lines.append("public final class QQEmoji {")
lines.append("")
lines.append("    private static final Map<String, String> FACES = Map.ofEntries(")
entries = []
for i, (fid, desc) in enumerate(pairs):
    entries.append(f'            Map.entry("{fid}", "{desc}")')
# Map.ofEntries 上限：参数可变，无硬限制（但过大要拆）；这里 100+ 条可用
lines.append(",\n".join(entries))
lines.append("    );")
lines.append("")
lines.append("    private QQEmoji() {")
lines.append("    }")
lines.append("")
lines.append("    /**")
lines.append("     * 表情码 → {@code [描述]}；未知码返回 {@code null}（调用方决定如何降级）。")
lines.append("     */")
lines.append("    public static String describe(String faceId) {")
lines.append("        if (faceId == null || faceId.isEmpty()) {")
lines.append("            return null;")
lines.append("        }")
lines.append("        String desc = FACES.get(faceId.trim());")
lines.append("        return desc == null ? null : \"[\" + desc + \"]\";")
lines.append("    }")
lines.append("")
lines.append("    /** 已知表情数量。 */")
lines.append("    public static int size() {")
lines.append("        return FACES.size();")
lines.append("    }")
lines.append("}")
out = REPO + r"\mod\src\main\java\com\kele\serverlink\util\QQEmoji.java"
io.open(out, "w", encoding="utf-8", newline="\n").write("\n".join(lines) + "\n")
print("generated:", out)
