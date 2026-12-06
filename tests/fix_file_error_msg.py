# -*- coding: utf-8 -*-
"""1) 错误原因不再被吞 2) 发文件改为「先下载到本地再上传」。"""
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


# ---------- 1) checkResponse 显示 wording ----------
edit(r"qq\OneBotGateway.java", [
    ('''        String message = resp.has("message") && !resp.get("message").isJsonNull()
                ? resp.get("message").getAsString() : "";
        throw new QQGatewayException(action + " 失败 (retcode=" + retcode + "): " + message);''',
     '''        // 错误原因可能在 message，也可能在 wording（内置转接器的 failed()
        // 只写 wording）—— 之前只读 message，导致真实原因被吞成空字符串，
        // 用户只看到「retcode=100」根本没法排查
        String message = "";
        for (String key : new String[]{"message", "wording", "msg"}) {
            if (resp.has(key) && !resp.get(key).isJsonNull()) {
                String v = resp.get(key).getAsString();
                if (v != null && !v.isEmpty()) {
                    message = v;
                    break;
                }
            }
        }
        if (message.isEmpty()) {
            message = resp.toString();
        }
        throw new QQGatewayException(action + " 失败 (retcode=" + retcode + "): " + message);''',
     "checkResponse wording"),
])

# ---------- 2) failed() 同时写 message（兼容 OneBot 习惯） ----------
edit(r"qq\EmbeddedGensokyo.java", [
    ('''    private static JsonObject failed(String why) {
        JsonObject out = new JsonObject();
        out.addProperty("status", "failed");
        out.addProperty("retcode", 100);
        out.addProperty("wording", why);
        return out;
    }''',
     '''    private static JsonObject failed(String why) {
        JsonObject out = new JsonObject();
        out.addProperty("status", "failed");
        out.addProperty("retcode", 100);
        // OneBot v11 习惯用 message，kz 习惯用 wording —— 两个都写，
        // 上层无论读哪个都能拿到原因
        out.addProperty("wording", why);
        out.addProperty("message", why);
        return out;
    }''', "failed both keys"),
])

print("---- phase 1 done ----")
