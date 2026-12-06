# -*- coding: utf-8 -*-
"""EmbeddedGensokyo 改用 QQReplyPool 池化（与 gensokyo 同策略）+ 升 1.0.11。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod"
P = R + r"\src\main\java\com\kele\serverlink\qq\EmbeddedGensokyo.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 群发送：交给 client 的 replyPool（msgId=null 时 client 会自动 take）
rep('''        String replyMsgId = takeMessageId(openid);
        Integer replySeq = nextSeqFor(openid, replyMsgId);
        if (replySeq == null) {
            replyMsgId = null;   // 被动回复次数用尽 → 主动消息
        }
        JsonObject resp = api.sendGroupMessage(openid, content, replyMsgId, replySeq);''',
    '''        // **交给 QQReplyPool 池化**（gensokyo 的做法）：
        // 每条收到的消息都被 add 进池，发送时 take 出一个「还没用满 5 次」的
        // msg_id，各自 seq 从 1 开始 —— 连发再多条也不会撞官方的单 msg_id
        // 上限。旧实现固定用「最近一条 msg_id」，连发 5 条后只能转主动消息
        // （有配额），这才是「短时间多条丢消息」的真正来源。
        JsonObject resp = api.sendGroupMessage(openid, content, null, null);''',
    "group -> pool")

# 私聊发送：同样交给池
rep('''        String c2cKey = "c2c:" + openid;
        String replyMsgId = takeMessageId(c2cKey);
        Integer replySeq = nextSeqFor(c2cKey, replyMsgId);
        if (replySeq == null) {
            replyMsgId = null;
        }
        JsonObject resp = api.sendUserMessage(openid, content, replyMsgId, replySeq);''',
    '''        // 同上：交给 QQReplyPool 池化（key 为 "c2c:" + openid，与投递处一致）
        JsonObject resp = api.sendUserMessage(openid, content, null, null);''',
    "c2c -> pool")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")

# 升 1.0.11
EDITS = [
    (r"\build.gradle", "version = '1.0.10'", "version = '1.0.11'"),
    (r"\src\main\resources\META-INF\neoforge.mods.toml",
     'version = "1.0.10"', 'version = "1.0.11"'),
    (r"\src\main\java\com\kele\serverlink\command\CommandSystem.java",
     'VERSION = "1.0.10"', 'VERSION = "1.0.11"'),
    (r"\src\main\java\com\kele\serverlink\system\UpdateChecker.java",
     'CURRENT_VERSION = "1.0.10"', 'CURRENT_VERSION = "1.0.11"'),
]
for rel, a, b in EDITS:
    p = R + rel
    s = io.open(p, encoding="utf-8").read()
    if a in s:
        io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(a, b))
        print("bumped", rel.split("\\")[-1])
    else:
        print("MISS", rel.split("\\")[-1])
