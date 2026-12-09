# -*- coding: utf-8 -*-
"""mod 侧：#mcdr 写 pending 请求 + 轮询回传文件发群。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- 1) CommandSystem.handleMcdr：写 pending ----------
edit(r"command\CommandSystem.java", [
    ('''        String time = java.time.LocalTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
        System.out.println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;''',
     '''        String time = java.time.LocalTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
        // **结果回传**：MCDR 插件执行完后把结果写进 mcdr_reply.json 的
        // replies 数组，mod 每秒轮询发到发起群（之前结果只在控制台，
        // 群里看不到任何反馈，用户以为命令没生效）。
        writeMcdrPending(ctx.groupId, cmd);
        System.out.println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);
        reply.accept(Lang.t("k.8cbdf774bb") + cmd);
        return true;''', "write pending"),

    # 新增 pending/replies 工具方法（放 handleMcdr 后面）
    ('''    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";''',
     '''    /** MCDR 转发标记（与 kelе_mod_updater 插件里的正则保持一致）。 */
    public static final String MCDR_MARKER = "[KELE_MCDR]";

    /** MCDR 回传文件（mod ↔ MCDR 插件的结果通道）。 */
    private java.nio.file.Path mcdrReplyFile;

    /** 设置 MCDR 回传文件路径（启动时调用一次）。 */
    public void setMcdrReplyFile(java.nio.file.Path file) {
        this.mcdrReplyFile = file;
    }

    /** 把「待执行的 MCDR 命令 + 发起群」写进回传文件（插件会读）。 */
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
    }

    /**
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
                if (group != null && !group.isEmpty() && sender != null) {
                    sender.accept(group, msg);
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
    }''', "poll method"),
])

print("---- mod side done ----")
