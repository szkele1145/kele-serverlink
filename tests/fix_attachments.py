# -*- coding: utf-8 -*-
"""修复 A3：ws/embedded 两条路径解析官方 attachments（图片消息不再整条丢）。"""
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


# ---------- 1) ws 直连：正文提取后追加 attachments ----------
edit(r"KeleServerLinkMod.java", [
    ('''        if (plain.isEmpty()) {
            return;
        }

        String displayName = "";''',
     '''        // **解析 attachments**（官方把图片/语音/文件放在这里，不在 content 里）：
        // 不解析的话纯图片消息会因下面 plain.isEmpty() 被整条丢弃
        // （审查 A3：QQ 发图游戏里完全没反应）。输出格式与 onebot 路径的
        // toPlainText 保持一致（[图片] 或 CICode）。
        plain = appendAttachments(plain, payload);

        if (plain.isEmpty()) {
            return;
        }

        String displayName = "";''', "ws attachments"),

    # 新增 appendAttachments 方法（放在 toPlainText 前面）
    ('''    private String toPlainText(List<Segment> segments) {''',
     '''    /**
     * 把官方消息里的 {@code attachments} 追加到正文。
     *
     * <p>官方群聊/单聊的图片、语音、视频、文件都放在 {@code attachments}
     * 数组里，{@code content} 可能为空 —— 不解析的话纯图片消息会被
     * 「正文为空」判定整条丢弃（QQ 发图游戏里完全没反应）。
     *
     * <p>输出与 {@link #toPlainText} 的 onebot 路径保持一致：
     * {@code chat_image} 开 → CICode（客户端装 ChatImage 可直接显示），
     * 关 → {@code [图片]} 占位。
     */
    private String appendAttachments(String plain, JsonObject payload) {
        if (payload == null || !payload.has("attachments")
                || !payload.get("attachments").isJsonArray()) {
            return plain;
        }
        boolean chatImage = config.getBoolean("connector.minecraft.chat_image", false);
        StringBuilder add = new StringBuilder();
        for (JsonElement el : payload.getAsJsonArray("attachments")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject a = el.getAsJsonObject();
            String type = str(a, "content_type", "");
            String url = str(a, "url", "");
            String filename = str(a, "filename", "");
            if (type.startsWith("image")) {
                if (chatImage && !url.isEmpty()) {
                    add.append("[[CICode,url=").append(url).append(",name=")
                            .append(filename.isEmpty() ? "图片" : filename).append("]]");
                } else {
                    add.append("[图片]");
                }
            } else if (type.startsWith("voice") || type.startsWith("audio")) {
                add.append("[语音]");
            } else if (type.startsWith("video")) {
                add.append("[视频]");
            } else if (!type.isEmpty()) {
                // 文件等：给个占位，避免消息被吞
                add.append(filename.isEmpty() ? "[文件]" : "[文件:" + filename + "]");
            }
        }
        if (add.length() == 0) {
            return plain;
        }
        return plain.isEmpty() ? add.toString() : plain + " " + add;
    }

    private String toPlainText(List<Segment> segments) {''', "appendAttachments method"),
])

# ---------- 2) embedded：事件内容追加图片段 ----------
edit(r"qq\EmbeddedGensokyo.java", [
    ('''        raw.add("message", contentToSegments(content));
        raw.addProperty("raw_message", content);''',
     '''        // 官方把图片/语音/文件放在 attachments（content 可能只有一个 @），
        // 不解析的话纯图片消息转出来的 message 段为空 → 下游丢弃
        JsonArray segs = contentToSegments(content);
        JsonArray attSegs = attachmentsToSegments(payload);
        if (attSegs != null) {
            for (JsonElement e : attSegs) {
                segs.add(e);
            }
        }
        raw.add("message", segs);
        raw.addProperty("raw_message", content);''', "embedded attachments"),

    ('''    private JsonArray contentToSegments(String content) {''',
     '''    /**
     * 官方 {@code attachments} → OneBot v11 message 段。
     *
     * <p>图片转 {@code image} 段（file/url 都填，下游 toPlainText 会渲染成
     * {@code [图片]} 或 CICode）；语音/视频/文件降级为文本段，避免消息被吞。
     *
     * @return 转换结果；没有 attachments 时返回 {@code null}
     */
    private JsonArray attachmentsToSegments(JsonObject payload) {
        if (payload == null || !payload.has("attachments")
                || !payload.get("attachments").isJsonArray()) {
            return null;
        }
        JsonArray out = new JsonArray();
        for (JsonElement el : payload.getAsJsonArray("attachments")) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject a = el.getAsJsonObject();
            String type = str(a, "content_type", "");
            String url = str(a, "url", "");
            String filename = str(a, "filename", "");
            if (type.startsWith("image")) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "image");
                JsonObject data = new JsonObject();
                data.addProperty("file", url.isEmpty() ? filename : url);
                if (!url.isEmpty()) {
                    data.addProperty("url", url);
                }
                if (!filename.isEmpty()) {
                    data.addProperty("name", filename);
                }
                seg.add("data", data);
                out.add(seg);
            } else if (type.startsWith("voice") || type.startsWith("audio")
                    || type.startsWith("video")) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "text");
                JsonObject data = new JsonObject();
                data.addProperty("text", type.startsWith("video") ? "[视频]" : "[语音]");
                seg.add("data", data);
                out.add(seg);
            } else if (!type.isEmpty()) {
                JsonObject seg = new JsonObject();
                seg.addProperty("type", "text");
                JsonObject data = new JsonObject();
                data.addProperty("text", filename.isEmpty() ? "[文件]" : "[文件:" + filename + "]");
                seg.add("data", data);
                out.add(seg);
            }
        }
        return out.size() == 0 ? null : out;
    }

    private JsonArray contentToSegments(String content) {''', "attachmentsToSegments method"),
])

print("---- attachments fix done ----")
