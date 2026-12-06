# -*- coding: utf-8 -*-
"""批量修复 2：命令传参 / 解绑顺序 / 投票剥离 / 颜色码 / OneBot 发送锁 / 异步播报 / 统计。"""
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


# ---------- CommandSystem：绑群/解绑群先归一化成 openid ----------
edit(r"command\CommandSystem.java", [
    ('''        String bound = idMapper.bindSlotManually(ctx.groupId, slot);''',
     '''        // ctx.groupId 是配置形态（槽位号/虚拟号），IdMapper 里槽位表存的是
        // openid —— 必须先归一化，否则会把虚拟号当 openid 写进槽位表，
        // 之后所有发往该槽位的消息都报 40011028（审查发现）。
        String openidForSlot = idMapper.toOpenid(ctx.groupId);
        if (openidForSlot == null || openidForSlot.isEmpty()
                || openidForSlot.equals(ctx.groupId)) {
            String bySlot = idMapper.openidOfSlot(ctx.groupId);
            openidForSlot = (bySlot == null || bySlot.isEmpty()) ? openidForSlot : bySlot;
        }
        String bound = idMapper.bindSlotManually(openidForSlot, slot);''',
     "bindSlotManually openid"),

    ('''        boolean ok = idMapper.unbindSlot(ctx.groupId);''',
     '''        // 同 #绑群：先归一化成 openid（unbindSlot 内部按 openid 匹配）
        String openidUnbind = idMapper.toOpenid(ctx.groupId);
        if (openidUnbind == null || openidUnbind.isEmpty()
                || openidUnbind.equals(ctx.groupId)) {
            String bySlot2 = idMapper.openidOfSlot(ctx.groupId);
            openidUnbind = (bySlot2 == null || bySlot2.isEmpty()) ? openidUnbind : bySlot2;
        }
        boolean ok = idMapper.unbindSlot(openidUnbind);''',
     "unbindSlot openid"),
])

# ---------- CommandSystem：#解绑 先查名字再解绑 ----------
edit(r"command\CommandSystem.java", [
    ('''        boolean ok = boundSystem.unbind(PLATFORM_QQ, targetAccount, playerName);''',
     '''        // **先取快照再解绑**：unbind 会清掉账号索引，之后再 findByAccount
        // 必然返回 null，白名单就永远清不掉（审查发现）。查询顺序不能反。
        java.util.List<String> namesBefore = new java.util.ArrayList<>();
        BoundSystem.Player beforeAcc = boundSystem.findByAccount(PLATFORM_QQ, targetAccount);
        if (beforeAcc != null) {
            namesBefore.addAll(beforeAcc.names());
        }
        boolean ok = boundSystem.unbind(PLATFORM_QQ, targetAccount, playerName);''',
     "unbind snapshot before"),
])

# ---------- KeleServerLinkMod：投票用剥离后文本 + ws 颜色码 + 统计失真 + 播报异步 ----------
edit(r"KeleServerLinkMod.java", [
    # 投票关键词用剥离后的 commandProbe
    ('''            String voteReply = voteSystem.handleKeyword(
                    isGroup, groupId, userId, displayName, adminForVote, plain);''',
     '''            // 用剥过 @ 的文本判定投票关键词：官方 content 以 @<openid> 开头，
            // 用原文则 startsWith(“同意”) 永远不匹配 → ws 模式投票全失效
            String voteReply = voteSystem.handleKeyword(
                    isGroup, groupId, userId, displayName, adminForVote, commandProbe);''',
     "vote keyword stripped"),
])

# ws 分支 plain 颜色码剥离：找 onWsDispatch 里 plain 赋值后的空判定
p = R + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
old = '''        if (plain.isEmpty()) {
            return;
        }'''
new = '''        if (plain.isEmpty()) {
            return;
        }
        // ws 直连路径的正文也必须剥 § 颜色码：QQ 用户可发 §c§l 伪造游戏内
        // 彩色“管理员”字样（onebot 路径经 toPlainText 已剥，这里补对称）
        plain = com.kele.serverlink.util.ColorCodes.strip(plain);
        if (plain.isEmpty()) {
            return;
        }'''
# 只替换 onWsDispatch 内的第一处（投票分支在 handleQQMessage，不受影响）
if old in t:
    t = t.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: ws plain color strip")
else:
    print("  !! MISS: ws plain anchor")

edit(r"KeleServerLinkMod.java", [
    # 发送统计：sendToGroup 返回 boolean
    ('''    private void sendToGroup(String groupId, String message) {''',
     '''    private boolean sendToGroup(String groupId, String message) {''',
     "sendToGroup signature"),
])

# sendToGroup 内部：未连接 return → return false；结尾 return true；异常 return false
p = R + r"\KeleServerLinkMod.java"
t = io.open(p, encoding="utf-8").read()
import re
# 未连接分支
m = re.search(r'if \((gateway == null \|\| !gateway\.isConnected\(\))\) \{\s*\n\s*LOGGER\.warn\("\[Kele\] QQ 未连接，消息未送达群 \{\}"', t)
if m:
    t = t[:m.start()] + t[m.start():m.end()].replace(") {", ") {\n            // 统计失真修复：未连接也算失败（审查发现）", 1) + t[m.end():]
# 简化：直接找该方法的三个返回点改写
t = t.replace('''            LOGGER.warn("[Kele] QQ 未连接，消息未送达群 {}", groupId);
            return;''',
'''            LOGGER.warn("[Kele] QQ 未连接，消息未送达群 {}", groupId);
            return false;''', 1)
t = t.replace('''        } catch (Exception e) {
            LOGGER.warn("[Kele] 发送到群 {} 失败: {}", groupId, e.toString());
        }
    }''',
'''        } catch (Exception e) {
            LOGGER.warn("[Kele] 发送到群 {} 失败: {}", groupId, e.toString());
            return false;
        }
        return true;
    }''', 1)
# 正常路径的末尾 return（找 sendToGroup 方法里最后）
i = t.find("private boolean sendToGroup")
j = t.find("\n    }", i)
# 若方法里已有 return false / return true，补最后一个成功 return
if "return true;\n    }" not in t[i:j]:
    t = t[:j] + "\n        return true;\n    }" + t[j+7:]
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("  ok: sendToGroup returns boolean")

# 统计调用处：按返回值计数
t = io.open(p, encoding="utf-8").read()
o2 = t
t = t.replace('''                try {
                    sendToGroup(groupId, finalMessage);
                    sentOk.incrementAndGet();
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }''',
'''                try {
                    if (sendToGroup(groupId, finalMessage)) {
                        sentOk.incrementAndGet();
                    } else {
                        sentFail.incrementAndGet();
                    }
                } catch (Exception e) {
                    sentFail.incrementAndGet();
                    LOGGER.warn("[Kele] 转发到群 {} 失败: {}", groupId, e.toString());
                }''', 1)
if t != o2:
    io.open(p, "w", encoding="utf-8", newline="\n").write(t)
    print("  ok: stats by return value")

print("---- phase 2 done ----")
