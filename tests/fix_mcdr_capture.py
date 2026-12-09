# -*- coding: utf-8 -*-
"""#mcdr：改为控制台捕获方案（通用，无需插件适配）。"""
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


# 1) 字段：捕获状态
rep('''    /** MCDR 回传文件（mod ↔ MCDR 插件的结果通道）。 */
    private java.nio.file.Path mcdrReplyFile;

    /** 设置 MCDR 回传文件路径（启动时调用一次）。 */
    public void setMcdrReplyFile(java.nio.file.Path file) {
        this.mcdrReplyFile = file;
    }''',
    '''    /**
     * MCDR 输出捕获状态。
     *
     * <p><b>通用方案（用户指出的正确思路）</b>：mod 自己重定向 System.out
     * （见 {@link com.kele.serverlink.mc.ConsoleTee}），MCDR 及任何插件的
     * 控制台输出都会流经这里 —— 捕获命令执行后的输出发回群，
     * <b>不需要每个插件单独适配</b>。
     */
    private volatile String mcdrCaptureGroup;
    private volatile long mcdrCaptureUntil;
    private final StringBuilder mcdrCaptureBuf = new StringBuilder();
    private volatile java.util.function.Consumer<String> mcdrCaptureSink;

    /** 设置输出捕获（由主类在启动时接 ConsoleTee）。 */
    public void setConsoleSink(java.util.function.Consumer<String> sink) {
        this.mcdrCaptureSink = sink;
    }

    /** 当前是否有正在进行的 MCDR 输出捕获。 */
    public boolean isCapturing() {
        return mcdrCaptureSink != null && mcdrCaptureGroup != null;
    }''', "capture fields")

# 2) handleMcdr：启动捕获
rep('''        // **结果回传**：MCDR 插件执行完后把结果写进 mcdr_reply.json 的
        // replies 数组，mod 每秒轮询发到发起群（之前结果只在控制台，
        // 群里看不到任何反馈，用户以为命令没生效）。
        writeMcdrPending(ctx.groupId, cmd);''',
    '''        // **结果回传（控制台捕获）**：mod 重定向了 System.out，MCDR 及
        // 所有插件的输出都会流经 ConsoleTee。命令发出后开 10 秒捕获窗，
        // 期间的控制台输出发回发起群 —— 通用方案，任何插件无需适配。
        startMcdrCapture(ctx.groupId);''', "start capture")

# 3) 新增捕获方法（替换 writeMcdrPending 旧实现）
rep('''    /** 把「待执行的 MCDR 命令 + 发起群」写进回传文件（插件会读）。 */
    private void writeMcdrPending(String groupId, String cmd) {
        java.nio.file.Path f = mcdrReplyFile;
        if (f == null || groupId == null || groupId.isEmpty()) {
            return;
        }
        try {
            com.google.gson.JsonObject data = new com.google.gson.JsonObject();
            java.nio.file.Path pf = f;
            if (java.nio.file.Files.exists(pf)) {
                try {
                    data = com.google.gson.JsonParser.parseString(
                            java.nio.file.Files.readString(pf, java.nio.charset.StandardCharsets.UTF_8))
                            .getAsJsonObject();
                } catch (Exception ignored) {
                    // 文件坏了就重建
                }
            }
            com.google.gson.JsonObject pending = new com.google.gson.JsonObject();
            pending.addProperty("group", groupId);
            pending.addProperty("cmd", cmd);
            data.add("pending", pending);
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 写 pending 失败：{}", e.toString());
        }
    }''',
    '''    /** 开始捕获控制台输出（10 秒窗口），期间输出发到该群。 */
    private void startMcdrCapture(String groupId) {
        synchronized (mcdrCaptureBuf) {
            mcdrCaptureBuf.setLength(0);
        }
        mcdrCaptureGroup = groupId;
        mcdrCaptureUntil = System.currentTimeMillis() + 10_000L;
    }

    /** 由 ConsoleTee 回调：一行控制台输出。 */
    public void onConsoleLine(String line) {
        java.util.function.Consumer<String> sink = mcdrCaptureSink;
        if (sink == null) {
            return;
        }
        String g = mcdrCaptureGroup;
        if (g == null) {
            return;
        }
        // 捕获窗过期 → 结束，把攒到的输出发出去
        if (System.currentTimeMillis() > mcdrCaptureUntil) {
            mcdrCaptureGroup = null;
            flushCapture(g);
            return;
        }
        // 过滤噪音：自己伪造的玩家聊天行、心跳、以及常见日志前缀
        if (line.contains("<" + config.getString("mcdr.executor_name", "KeleBot") + ">")
                || line.contains("心跳") || line.contains("收到帧")) {
            return;
        }
        synchronized (mcdrCaptureBuf) {
            if (mcdrCaptureBuf.length() < 3500) {
                mcdrCaptureBuf.append(line).append('\\n');
            }
        }
    }

    /** 把捕获到的输出发到群（异步）。 */
    private void flushCapture(String groupId) {
        String text;
        synchronized (mcdrCaptureBuf) {
            if (mcdrCaptureBuf.length() == 0) {
                return;
            }
            text = mcdrCaptureBuf.toString();
            mcdrCaptureBuf.setLength(0);
        }
        // 去掉 § 颜色码与时间戳前缀，压缩空白行
        text = text.replaceAll("§.", "")
                .replaceAll("\\\\[\\\\d{2}:\\\\d{2}:\\\\d{2}\\\\] ", "")
                .replaceAll("\\\\n{2,}", "\\n").trim();
        if (text.isEmpty() || groupId == null) {
            return;
        }
        String out = text;
        ioExecutors[0].execute(() -> {
            try {
                if (gateway != null && gateway.isConnected()) {
                    gateway.sendGroupMessage(groupId,
                            java.util.List.of(com.kele.serverlink.onebot.Segment.text(
                                    "[MCDR]\\n" + out)));
                }
            } catch (Exception e) {
                LOGGER.warn("[MCDR] 回传到群 {} 失败：{}", groupId, e.toString());
            }
        });
    }''', "capture methods")

# 4) pollMcdrReplies 改为只做「过期 flush」
rep('''    /**
     * 轮询回传文件，把 MCDR 插件执行的结果发到对应群。
     *
     * <p>每秒调用（挂在秒级调度上）。读到 replies 就发群并清空 ——
     * 这是「MCDR 执行结果回传 QQ」的通道。
     */
    public void pollMcdrReplies() {
        java.nio.file.Path f = mcdrReplyFile;
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            String text = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            com.google.gson.JsonObject data = com.google.gson.JsonParser
                    .parseString(text).getAsJsonObject();
            if (!data.has("replies") || !data.get("replies").isJsonArray()) {
                return;
            }
            com.google.gson.JsonArray arr = data.getAsJsonArray("replies");
            if (arr.size() == 0) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (var el : arr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                com.google.gson.JsonObject o = el.getAsJsonObject();
                String group = o.has("group") ? o.get("group").getAsString() : "";
                String msg = o.has("text") ? o.get("text").getAsString() : "";
                if (msg.isEmpty()) {
                    continue;
                }
                // 去掉 MCDR 的 § 颜色码
                msg = msg.replaceAll("§.", "");
                if (group != null && !group.isEmpty()
                        && gateway != null && gateway.isConnected()) {
                    try {
                        gateway.sendGroupMessage(group,
                                java.util.List.of(com.kele.serverlink.onebot.Segment.text(msg)));
                    } catch (Exception e2) {
                        LOGGER.warn("[MCDR] 回传发送到群 {} 失败：{}", group, e2.toString());
                    }
                }
                sb.append(msg).append('\\n');
            }
            // 清空已发送的 replies
            data.add("replies", new com.google.gson.JsonArray());
            java.nio.file.Files.writeString(f, data.toString(),
                    java.nio.charset.StandardCharsets.UTF_8);
            LOGGER.debug("[MCDR] 已回传 {} 条结果到群", arr.size());
        } catch (Exception e) {
            LOGGER.warn("[MCDR] 轮询回传失败：{}", e.toString());
        }
    }''',
    '''    /**
     * 秒级调度回调：捕获窗过期就把攒到的输出发群。
     */
    public void pollMcdrReplies() {
        String g = mcdrCaptureGroup;
        if (g != null && System.currentTimeMillis() > mcdrCaptureUntil) {
            mcdrCaptureGroup = null;
            flushCapture(g);
        }
    }''', "poll simplification")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
