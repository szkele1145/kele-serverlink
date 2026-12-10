package com.kele.serverlink.onebot;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * OneBot v11 消息段模型。
 *
 * <p>OneBot v11 的消息用「数组格式」或「字符串格式」两种，数组格式是
 * {@code [{"type":"text","data":{"text":"..."}}]}。本 mod 内部统一用
 * {@link Segment} 表示，发送时转成数组格式（兼容性最好）。
 */
public final class Segment {

    /** 段类型。 */
    public final String type;
    /** 段数据。 */
    public final JsonObject data;

    public Segment(String type, JsonObject data) {
        this.type = type;
        this.data = data == null ? new JsonObject() : data;
    }

    public static Segment text(String text) {
        JsonObject d = new JsonObject();
        d.addProperty("text", text == null ? "" : text);
        return new Segment("text", d);
    }

    public static Segment at(String qq) {
        JsonObject d = new JsonObject();
        d.addProperty("qq", qq == null ? "all" : qq);
        return new Segment("at", d);
    }

    public static Segment image(String file) {
        JsonObject d = new JsonObject();
        d.addProperty("file", file == null ? "" : file);
        return new Segment("image", d);
    }

    public static Segment face(String id) {
        JsonObject d = new JsonObject();
        d.addProperty("id", id == null ? "" : id);
        return new Segment("face", d);
    }

    /** 取该段的文本内容（仅 text 段有）。 */
    public String getText() {
        if (!"text".equals(type)) {
            return "";
        }
        JsonElement e = data.get("text");
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    /** 取该段引用的目标 id（at 段的 qq）。 */
    public String getTarget() {
        JsonElement e = data.get("qq");
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    /**
     * 取表情码（face 段的 id）。
     *
     * <p>兼容 {@code id} 与部分实现的 {@code face_id} 两种字段名。
     */
    public String getFaceId() {
        if (!"face".equals(type)) {
            return "";
        }
        JsonElement e = data.get("id");
        if (e == null || e.isJsonNull()) {
            e = data.get("face_id");
        }
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    /** 序列化为 OneBot 数组格式。 */
    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.add("data", data);
        return o;
    }

    /**
     * 解析 OneBot v11 消息（数组格式或字符串格式）。
     *
     * <p>字符串格式按 OneBot v11 规范解析 CQ 码：
     * {@code [CQ:at,qq=123]} / {@code [CQ:image,file=xxx]}。
     */
    public static List<Segment> parseMessage(JsonElement raw) {
        List<Segment> out = new ArrayList<>();
        if (raw == null || raw.isJsonNull()) {
            return out;
        }
        if (raw.isJsonArray()) {
            for (JsonElement item : raw.getAsJsonArray()) {
                if (!item.isJsonObject()) {
                    continue;
                }
                JsonObject obj = item.getAsJsonObject();
                String type = obj.has("type") ? obj.get("type").getAsString() : "text";
                JsonObject data = obj.has("data") && obj.get("data").isJsonObject()
                        ? obj.getAsJsonObject("data") : new JsonObject();
                // 兼容「简化格式」：{"type":"text","text":"..."}
                if (!obj.has("data") && obj.has("text")) {
                    JsonObject d2 = new JsonObject();
                    d2.addProperty("text", obj.get("text").getAsString());
                    data = d2;
                }
                out.add(new Segment(type, data));
            }
            return out;
        }
        if (raw.isJsonPrimitive()) {
            // 字符串格式：解析 CQ 码
            String text = raw.getAsString();
            int i = 0;
            StringBuilder plain = new StringBuilder();
            while (i < text.length()) {
                int start = text.indexOf("[CQ:", i);
                if (start < 0) {
                    plain.append(text, i, text.length());
                    break;
                }
                plain.append(text, i, start);
                int end = text.indexOf(']', start);
                if (end < 0) {
                    plain.append(text, start, text.length());
                    break;
                }
                String body = text.substring(start + 4, end);
                Segment seg = parseCq(body);
                if (seg != null) {
                    if (plain.length() > 0) {
                        out.add(text(plain.toString()));
                        plain.setLength(0);
                    }
                    out.add(seg);
                }
                i = end + 1;
            }
            if (plain.length() > 0) {
                out.add(text(plain.toString()));
            }
            return out;
        }
        if (raw.isJsonObject()) {
            // 某些实现把消息包成 {"message": ...}
            JsonObject obj = raw.getAsJsonObject();
            if (obj.has("message")) {
                return parseMessage(obj.get("message"));
            }
            if (obj.has("raw_message")) {
                return parseMessage(obj.get("raw_message"));
            }
        }
        return out;
    }

    /** 解析 CQ 码主体（不含 {@code [CQ: ]} 包裹）。 */
    private static Segment parseCq(String body) {
        int comma = body.indexOf(',');
        String type = comma < 0 ? body : body.substring(0, comma);
        JsonObject data = new JsonObject();
        if (comma >= 0) {
            String rest = body.substring(comma + 1);
            for (String pair : rest.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = pair.substring(0, eq).trim();
                String v = pair.substring(eq + 1).trim();
                data.addProperty(k, v);
            }
        }
        return new Segment(type, data);
    }

    /** 序列化为 OneBot 数组格式。 */
    public static JsonArray toArray(List<Segment> segments) {
        JsonArray arr = new JsonArray();
        for (Segment s : segments) {
            arr.add(s.toJson());
        }
        return arr;
    }

    /** 从 JSON 文本解析（工具方法）。 */
    public static JsonObject parseObject(String json) {
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }
}
