# -*- coding: utf-8 -*-
"""pollMcdrReplies 恢复按 token 合并（on_info 逐行写回会刷屏）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

start = t.find("    public void pollMcdrReplies() {")
assert start > 0
j = t.find("{", start)
depth = 0
k = j
while k < len(t) and depth >= 0:
    if t[k] == "{":
        depth += 1
    elif t[k] == "}":
        depth -= 1
    k += 1

new = '''    public void pollMcdrReplies() {
        String g = consoleCaptureGroup;
        if (g != null && System.currentTimeMillis() > consoleCaptureUntil) {
            consoleCaptureGroup = null;
            flushConsoleCapture(g);
        }
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();
            if (!data.has("replies") || !data.get("replies").isJsonArray()) {
                return;
            }
            com.google.gson.JsonArray arr = data.getAsJsonArray("replies");
            if (arr.size() == 0) {
                return;
            }
            // 按 token 合并成一条消息（去重 + 保序），避免逐行刷屏
            java.util.Map<String, java.util.List<String>> byToken =
                    new java.util.LinkedHashMap<>();
            java.util.Map<String, String> groupByToken =
                    new java.util.LinkedHashMap<>();
            for (var el : arr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                com.google.gson.JsonObject item = el.getAsJsonObject();
                String token = item.has("token") ? item.get("token").getAsString() : "default";
                String group = item.has("group") ? item.get("group").getAsString() : "";
                String msg = item.has("text") ? item.get("text").getAsString() : "";
                if (msg.isEmpty()) {
                    continue;
                }
                String clean = msg.replaceAll("§.", "");
                java.util.List<String> lines =
                        byToken.computeIfAbsent(token, x -> new java.util.ArrayList<>());
                if (!lines.contains(clean)) {
                    lines.add(clean);
                }
                if (!group.isEmpty()) {
                    groupByToken.put(token, group);
                }
            }
            data.add("replies", new com.google.gson.JsonArray());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
            for (java.util.Map.Entry<String, java.util.List<String>> e : byToken.entrySet()) {
                String token = e.getKey();
                String gid = groupByToken.getOrDefault(token, "");
                if (gid.isEmpty()) {
                    continue;
                }
                final String out = "[MCDR]\\n" + String.join("\\n", e.getValue()).trim();
                final String target = gid;
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    if (gateway != null && gateway.isConnected()) {
                        try {
                            gateway.sendGroupMessage(target,
                                    java.util.List.of(com.kele.serverlink.onebot.Segment.text(out)));
                        } catch (Exception ex) {
                            LOGGER.warn("[MCDR] 回传群 {} 失败：{}", target, ex.toString());
                        }
                    }
                });
            }
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询桥接失败：{}", e.toString());
        }
    }
'''
t = t[:start] + new + t[k:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("poll rewritten")
