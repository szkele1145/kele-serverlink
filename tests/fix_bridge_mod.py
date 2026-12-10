# -*- coding: utf-8 -*-
"""mod 侧：#mcdr 走文件桥接（检测握手），不通则发插件下载链接。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) #mcdr 执行部分：伪造 stdout → 桥接文件（带握手检测）
old = '''        // 伪造 stdout 行让 MCDR 执行命令（真机验证有效）：
        //   格式必须带 [minecraft/MinecraftServer] 段，且用真实在线玩家名
        //   （QB 等插件检查 MC 真实玩家表，机器人名会被拒）
        // 无人在线时 MCDR 命令无法执行 —— 回档请用 mod 自带的 #备份/#回档
        com.kele.serverlink.mc.ConsoleTee.rawOut()
                .println("[" + time + "] [Server thread/INFO] [minecraft/MinecraftServer]: <"
                        + execName + "> " + cmd);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;'''

new = '''        // **文件桥接**：不占用端口，通过 config/keleserverlink/mcdr_bridge.json
        // 与 MCDR 插件通信。插件用 execute_command（console 身份）执行，
        // 无人在线也能回档；结果写回文件，mod 轮询发群。
        // 先检测握手（plugin_ready）—— 没装插件就发下载链接，不假装执行。
        if (!bridgeReady()) {
            reply.accept("[MCDR] 未检测到桥接插件（或插件未就绪）。\\n"
                    + "请下载 kele_bridge.mcdr 放进 MCDR 的 plugins/ 目录并重启 MCDR：\\n"
                    + "https://github.com/szkele1145/kele-serverlink/releases/latest\\n"
                    + "（不占用端口，装好后 #mcdr 会自动生效）");
            return true;
        }
        writeMcdrBridgeRequest(cmd, ctx.groupId);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;'''
rep(old, new, "mcdr -> bridge with handshake")

# 2) 桥接方法（替换旧的捕获方法块）
# 先找现有桥接相关方法区的起点
start = t.find("    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */")
assert start > 0, "anchor"

# 保留 MCDR_MARKER 常量，替换后面的捕获区到 handleExecute 之前
marker_end = t.find("    private boolean handleExecute(", start)
assert marker_end > start, "handleExecute anchor"

bridge = '''    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";

    /** MCDR 桥接文件（mod ↔ 桥接插件，无端口）。 */
    private java.nio.file.Path mcdrBridgeFile;

    /** 设置 MCDR 桥接文件路径（启动时调用）。 */
    public void setMcdrBridgeFile(java.nio.file.Path file) {
        this.mcdrBridgeFile = file;
    }

    /** 读桥接文件（不存在返回空对象）。 */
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
    }

    /** 检测桥接插件是否连通（握手）。 */
    private boolean bridgeReady() {
        com.google.gson.JsonObject data = readBridge();
        return data.has("plugin_ready") && data.get("plugin_ready").isJsonPrimitive()
                && data.get("plugin_ready").getAsBoolean();
    }

    /** 把命令 + 群号写进桥接文件。 */
    private void writeMcdrBridgeRequest(String cmd, String groupId) {
        java.nio.file.Path f = mcdrBridgeFile;
        if (f == null) {
            return;
        }
        try {
            com.google.gson.JsonObject data = readBridge();
            com.google.gson.JsonObject req = new com.google.gson.JsonObject();
            req.addProperty("cmd", cmd);
            req.addProperty("group", groupId == null ? "" : groupId);
            req.addProperty("token", String.valueOf(System.currentTimeMillis())
                    + "-" + java.util.concurrent.ThreadLocalRandom.current().nextInt(100000));
            data.add("request", req);
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 写桥接文件失败：{}", e.toString());
        }
    }

    /**
     * 秒级调度：轮询桥接文件的 replies，发到对应群并清空。
     * 同时把 mod 侧状态写入文件（供插件/诊断查看）。
     */
    public void pollMcdrReplies() {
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
            for (var el : arr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                com.google.gson.JsonObject item = el.getAsJsonObject();
                String group = item.has("group") ? item.get("group").getAsString() : "";
                String text = item.has("text") ? item.get("text").getAsString() : "";
                if (text.isEmpty()) {
                    continue;
                }
                text = text.replaceAll("§.", "");
                final String out = text;
                final String gid = group;
                // 异步发送，不阻塞秒级调度线程
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    if (gid != null && !gid.isEmpty() && gateway != null && gateway.isConnected()) {
                        try {
                            gateway.sendGroupMessage(gid,
                                    java.util.List.of(com.kele.serverlink.onebot.Segment.text(
                                            "[MCDR]\\n" + out)));
                        } catch (Exception e) {
                            LOGGER.warn("[MCDR] 回传群 {} 失败：{}", gid, e.toString());
                        }
                    }
                });
            }
            data.add("replies", new com.google.gson.JsonArray());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询桥接失败：{}", e.toString());
        }
    }

'''
t = t[:start] + bridge + t[marker_end:]
print("  ok: bridge methods")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
