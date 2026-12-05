# -*- coding: utf-8 -*-
"""1) msg_id 按会话记录（多群回复修复）2) 版本升 1.0.1"""
import io
import re
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
BASE = r"F:\vibe coding工程\gugubot-qq-ws\mod"


def edit(path, pairs):
    p = BASE + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- EmbeddedGensokyo：msg_id 按会话 ----------
edit(r"src\main\java\com\kele\serverlink\qq\EmbeddedGensokyo.java", [
    ('''    /** 最近一条收到的官方消息 id（用于被动回复，避免主动消息限额）。 */
    private volatile String lastMessageId = "";''',
     '''    /**
     * 每个会话（群 openid / 用户 openid）最近一条消息 id，用于**被动回复**
     * （带 msg_id 不占主动消息额度）。
     *
     * <p>必须按会话分开记：官方 msg_id 有生命周期且绑定会话，拿 A 群的
     * msg_id 去回 B 群会被拒（自查发现的缺陷，原来是全局单值）。
     */
    private final java.util.Map<String, String> lastMsgIdBySession =
            new java.util.concurrent.ConcurrentHashMap<>();''', "field"),

    ('''        String msgId = str(payload, "id", "");
        if (!msgId.isEmpty()) {
            lastMessageId = msgId;
        }''',
     '''        String msgId = str(payload, "id", "");
        if (!msgId.isEmpty()) {
            // 群消息按 group_openid 记，私聊按 user openid 记
            String sessionKey = isGroup ? groupOpenid : ("c2c:" + userOpenid);
            lastMsgIdBySession.put(sessionKey, msgId);
        }''', "record per session"),

    ('JsonObject resp = api.sendGroupMessage(openid, content, takeMessageId(), nextSeq());',
     'JsonObject resp = api.sendGroupMessage(openid, content, takeMessageId(openid), nextSeq());',
     "group send"),

    ('''        JsonObject resp = api.sendUserMessage(openid, content, takeMessageId(), nextSeq());''',
     '''        JsonObject resp = api.sendUserMessage(openid, content,
                takeMessageId("c2c:" + openid), nextSeq());''', "private send"),

    ('''    /** 取最近一条消息 id（被动回复），用后不清空（官方允许多次回复同一 msg_id）。 */
    private String takeMessageId() {
        return lastMessageId.isEmpty() ? null : lastMessageId;
    }''',
     '''    /** 取该会话最近一条消息 id（被动回复），用后不清空（官方允许多次回复同一 msg_id）。 */
    private String takeMessageId(String sessionKey) {
        return lastMsgIdBySession.get(sessionKey);
    }''', "take msgid"),
])

# ---------- 版本 1.0.1 ----------
p = BASE + r"\src\main\resources\META-INF\neoforge.mods.toml"
t = io.open(p, encoding="utf-8").read()
t = t.replace('version = "1.0.0"', 'version = "1.0.1"')
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("mods.toml -> 1.0.1")

p = BASE + r"\build.gradle"
t = io.open(p, encoding="utf-8").read()
t2 = re.sub(r"version\s*=\s*'1\.0\.0'", "version = '1.0.1'", t)
if t2 != t:
    io.open(p, "w", encoding="utf-8", newline="\n").write(t2)
    print("build.gradle -> 1.0.1")
else:
    print("build.gradle: version line not matched")
    for line in t.splitlines():
        if "version" in line and "=" in line:
            print("   ", line.strip())

p = BASE + r"\src\main\java\com\kele\serverlink\command\CommandSystem.java"
t = io.open(p, encoding="utf-8").read()
t = t.replace('private static final String MOD_VERSION = "1.0.0";',
              'private static final String MOD_VERSION = "1.0.1";')
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("MOD_VERSION -> 1.0.1")
