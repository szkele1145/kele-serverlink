# -*- coding: utf-8 -*-
"""把内置转接器接进架构：
1. OneBotClient implements OneBotTransport
2. OneBotGateway 字段类型 -> OneBotTransport
3. 主类：embedded 模式启动官方栈 + EmbeddedGensokyo + OneBotGateway
4. 撤掉之前直接在 onWsDispatch 里塞的 embedded 分支（逻辑移进 EmbeddedGensokyo）
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, rules):
    p = BASE + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    orig = t
    for old, new, why in rules:
        if old not in t:
            print("  !! MISS:", path, "|", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", path, "|", why)
    if t != orig:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- 1) OneBotClient implements ----------
edit(r"onebot\OneBotClient.java", [
    ("public final class OneBotClient {",
     "public final class OneBotClient implements "
     "com.kele.serverlink.qq.OneBotTransport {", "implements"),
])

# ---------- 2) OneBotGateway 字段 ----------
edit(r"qq\OneBotGateway.java", [
    ("private final OneBotClient client;",
     "private final OneBotTransport client;", "field type"),
    ("public OneBotGateway(OneBotClient client) {",
     "public OneBotGateway(OneBotTransport client) {", "ctor"),
])

# ---------- 3) 主类 ----------
edit(r"KeleServerLinkMod.java", [
    # 字段：内置转接器
    ("""    private boolean embeddedOneBot;""",
     """    private boolean embeddedOneBot;
    /** 内置官方转接器实例（embeddedOneBot 时非空）。 */
    private EmbeddedGensokyo embeddedGensokyo;""", "field embedded"),

    # startWsMode：embedded 时创建 EmbeddedGensokyo 并用它做网关
    ("""        WsGateway wsGateway = new WsGateway(wsClient, wsApi);""",
     """        if (embeddedOneBot) {
            // 内置转接器：复用官方协议栈，但对外表现为 OneBot 传输层。
            // 上层走 OneBotGateway（onebot 语义）→ EmbeddedGensokyo → 官方 API。
            embeddedGensokyo = new EmbeddedGensokyo(wsApi, idMapper, config, appid);
            gateway = new OneBotGateway(embeddedGensokyo);
            LOGGER.info("[Kele] 内置官方转接器已启用（OneBot v11 → QQ 官方协议，进程内转换）");
            wsClient.start();
            return;
        }
        WsGateway wsGateway = new WsGateway(wsClient, wsApi);""", "embedded gateway"),

    # 撤掉之前 onWsDispatch 里的 embedded 分支（改为转 onebot 事件交给 onOneBotEvent）
    ("""        // ---- 内置官方转接器：转成 OneBot v11 事件，走上层 onebot 逻辑 ----
        // 为什么要转换而不是直接调 handleQQMessage：embedded 的价值就是
        // 「不装 gensokyo 也能用 onebot 模式」，那么它的消息就必须以 onebot
        // 语义进入系统（消息段、群号/用户号形态、命令解析前缀），否则绑定/
        // 投票/关键词会出现「两种模式行为不一致」——那正是用户要避免的。
        if (embeddedOneBot) {
            String botId = currentSelfId();
            JsonObject raw = new JsonObject();
            raw.addProperty("post_type", "message");
            raw.addProperty("message_type", isGroup ? "group" : "private");
            raw.addProperty("group_id", groupId);
            // 群里也用虚拟用户号：绑定/投票按人记录，openid 太长且可能变
            raw.addProperty("user_id",
                    idMapper != null ? idMapper.toVirtualUser(userOpenid) : userOpenid);
            if (!botId.isEmpty()) {
                raw.addProperty("self_id", botId);
            }
            com.google.gson.JsonArray message = new com.google.gson.JsonArray();
            JsonObject textSeg = new JsonObject();
            textSeg.addProperty("type", "text");
            JsonObject textData = new JsonObject();
            textData.addProperty("text", plain);
            textSeg.add("data", textData);
            message.add(textSeg);
            raw.add("message", message);
            JsonObject sender = new JsonObject();
            sender.addProperty("nickname", displayName.isEmpty() ? "QQ用户" : displayName);
            sender.addProperty("card", displayName);
            sender.addProperty("user_id", str(raw, "user_id", ""));
            raw.add("sender", sender);
            onOneBotEvent("message", isGroup ? "group" : "private", raw);
            return;
        }""",
     """        // ---- 内置官方转接器：官方事件 → OneBot v11 事件 → 上层 onebot 逻辑 ----
        // 转换在 EmbeddedGensokyo 内完成（真正的协议边界），这里只做转发 ——
        // 于是「内置转接器」与「外部 onebot 服务端」走同一条 onOneBotEvent 路径。
        if (embeddedOneBot && embeddedGensokyo != null) {
            JsonObject oneBotEvent = embeddedGensokyo.toOneBotEvent(eventType, payload, eventId);
            if (oneBotEvent != null) {
                onOneBotEvent("message",
                        str(oneBotEvent, "message_type", "group"), oneBotEvent);
            }
            return;
        }""", "embedded dispatch rewrite"),

    # stopConnector：清理内置转接器
    ("""    /** 停止连接器（两种模式共用清理）。 */""",
     """    /** 停止连接器（两种模式共用清理）。 */
    // 注：embeddedGensokyo 随 wsClient 一起销毁（字段置空见 stopConnector 实现）""", "comment"),
])

print("done")
