# -*- coding: utf-8 -*-
"""桥接路径双候选：mod 同时支持 serverDir/config 与 MCDR根/config。

- 握手检测：任一路径有 plugin_ready 就算连通
- 写 request：写到「已握手」的那个路径；都没握手就写两个
- 读 replies：两个都读
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(P, encoding="utf-8").read()
o = t

# 字段：改单路径为列表
old = '''    /** MCDR 桥接文件（mod ↔ 桥接插件，无端口）。 */
    private java.nio.file.Path mcdrBridgeFile;

    /** 设置 MCDR 桥接文件路径（启动时调用）。 */
    public void setMcdrBridgeFile(java.nio.file.Path file) {
        this.mcdrBridgeFile = file;
    }'''
new = '''    /**
     * MCDR 桥接文件候选路径（mod ↔ 桥接插件，无端口）。
     *
     * <p>不同面板/启动方式下，服务器工作目录与 MCDR 根目录的相对关系不同：
     * 可能是 serverDir/config 或 serverDir/../config。两个都试，
     * 任一握手成功即可（真机：只用一个路径导致永远检测不到插件）。
     */
    private final java.util.List<java.nio.file.Path> mcdrBridgeFiles =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** 添加 MCDR 桥接文件候选路径（启动时调用，可多次）。 */
    public void setMcdrBridgeFile(java.nio.file.Path file) {
        if (file != null && !mcdrBridgeFiles.contains(file)) {
            mcdrBridgeFiles.add(file);
        }
    }'''
assert old in t, "field anchor"
t = t.replace(old, new, 1)
print("  ok: fields -> list")

# readBridge：合并读取（优先有 plugin_ready 的）
old2 = '''    /** 读桥接文件（不存在返回空对象）。 */
    private com.google.gson.JsonObject readBridge() {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return new com.google.gson.JsonObject();
        }
        try {
            String text = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            return com.google.gson.JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return new com.google.gson.JsonObject();
        }
    }'''
new2 = '''    /** 读取桥接文件：优先返回有 plugin_ready 的，否则返回第一个存在的。 */
    private com.google.gson.JsonObject readBridge() {
        com.google.gson.JsonObject first = null;
        for (java.nio.file.Path f : mcdrBridgeFiles) {
            if (f == null || !java.nio.file.Files.exists(f)) {
                continue;
            }
            try {
                com.google.gson.JsonObject d = com.google.gson.JsonParser
                        .parseString(java.nio.file.Files.readString(
                                f, java.nio.charset.StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (d.has("plugin_ready")) {
                    return d;
                }
                if (first == null) {
                    first = d;
                }
            } catch (Exception ignored) {
            }
        }
        return first == null ? new com.google.gson.JsonObject() : first;
    }

    /** 当前握手成功的桥接文件路径（没有返回 null）。 */
    private java.nio.file.Path readyBridgeFile() {
        for (java.nio.file.Path f : mcdrBridgeFiles) {
            if (f == null || !java.nio.file.Files.exists(f)) {
                continue;
            }
            try {
                com.google.gson.JsonObject d = com.google.gson.JsonParser
                        .parseString(java.nio.file.Files.readString(
                                f, java.nio.charset.StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (d.has("plugin_ready") && d.get("plugin_ready").isJsonPrimitive()
                        && d.get("plugin_ready").getAsBoolean()) {
                    return f;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }'''
assert old2 in t, "readBridge anchor"
t = t.replace(old2, new2, 1)
print("  ok: readBridge multi")

# bridgeReady 用 readyBridgeFile
old3 = '''    private boolean bridgeReady() {
        com.google.gson.JsonObject data = readBridge();
        return data.has("plugin_ready") && data.get("plugin_ready").isJsonPrimitive()
                && data.get("plugin_ready").getAsBoolean();
    }'''
new3 = '''    private boolean bridgeReady() {
        return readyBridgeFile() != null;
    }'''
assert old3 in t, "bridgeReady anchor"
t = t.replace(old3, new3, 1)
print("  ok: bridgeReady")

# writeMcdrBridgeRequest：写到握手路径，或所有候选
old4 = '''    private void writeMcdrBridgeRequest(String cmd, String groupId) {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();'''
new4 = '''    private void writeMcdrBridgeRequest(String cmd, String groupId) {
        java.nio.file.Path ready = readyBridgeFile();
        java.util.List<java.nio.file.Path> targets = new java.util.ArrayList<>();
        if (ready != null) {
            targets.add(ready);
        } else {
            targets.addAll(mcdrBridgeFiles);
        }
        for (java.nio.file.Path f : targets) {
        try {
            com.google.gson.JsonObject data = readBridge();'''
assert old4 in t, "writeRequest anchor"
t = t.replace(old4, new4, 1)
print("  ok: writeRequest loop start")

# 在 writeMcdrBridgeRequest 结尾补一个 }（原来是单层 try）
old5 = '''        } catch (Exception e) {
            LOGGER.warn("[MCDR] 写桥接文件失败：{}", e.toString());
        }
    }

    /**
     * 秒级调度：轮询桥接文件的 replies'''
new5 = '''        } catch (Exception e) {
            LOGGER.warn("[MCDR] 写桥接文件失败：{}", e.toString());
        }
        }
    }

    /**
     * 秒级调度：轮询桥接文件的 replies'''
assert old5 in t, "writeRequest end anchor"
t = t.replace(old5, new5, 1)
print("  ok: writeRequest loop end")

# pollMcdrReplies：轮询所有候选
old6 = '''    public void pollMcdrReplies() {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();'''
new6 = '''    public void pollMcdrReplies() {
        for (java.nio.file.Path f : mcdrBridgeFiles) {
        if (f == null || !java.nio.file.Files.exists(f)) {
            continue;
        }
        try {
            com.google.gson.JsonObject data = readBridge();'''
assert old6 in t, "poll anchor"
t = t.replace(old6, new6, 1)
print("  ok: poll loop start")

# 找 poll 的结尾（data.add("replies"... 之后）
old7 = '''            data.add("replies", new com.google.gson.JsonArray());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询桥接失败：{}", e.toString());
        }
    }'''
new7 = '''            data.add("replies", new com.google.gson.JsonArray());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询桥接失败：{}", e.toString());
        }
        }
    }'''
assert old7 in t, "poll end anchor"
t = t.replace(old7, new7, 1)
print("  ok: poll loop end")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
