# -*- coding: utf-8 -*-
"""在 onPlayerLogout 的播报前插入延迟离开逻辑（按方法体 + ASCII 锚点定位）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
t = io.open(P, encoding="utf-8").read()

anchor = 'private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {'
i = t.find(anchor)
if i < 0:
    print("method not found")
    raise SystemExit(1)
# 找方法体结束
depth = 0
j = t.find('{', i)
k = j
while k < len(t):
    if t[k] == '{':
        depth += 1
    elif t[k] == '}':
        depth -= 1
        if depth == 0:
            break
    k += 1
body = t[j:k]
marker = 'String msg = "['
pos = body.find(marker)
if pos < 0:
    print("msg marker not found in body")
    raise SystemExit(1)

insert = '''        // ---- 延迟离开播报（player_notice_cooldown）----
        // 冷却 > 0 时延迟播报：玩家闪退/重连时先别报，冷却结束还没回来才发；
        // 重进时 onPlayerLogin 会取消这条待发播报（见 leaveAt.remove）。
        long leaveCooldownMs = config.getInt("connector.minecraft.player_notice_cooldown", 0) * 1000L;
        if (leaveCooldownMs > 0) {
            leaveAt.put(name, System.currentTimeMillis());
            java.util.concurrent.ScheduledExecutorService sched = voteScheduler;
            if (sched != null) {
                try {
                    sched.schedule(() -> {
                        if (leaveAt.remove(name) != null) {
                            for (String g : noticeGroupIds()) {
                                sendToGroup(g, "[" + name + " \\u79bb\\u5f00\\u6e38\\u620f]");
                            }
                        }
                    }, leaveCooldownMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                    return;
                } catch (Exception e) {
                    LOGGER.warn("[Kele] \\u5ef6\\u8fdf\\u79bb\\u5f00\\u64ad\\u62a5\\u8c03\\u5ea6\\u5931\\u8d25: {}", e.toString());
                }
            }
            leaveAt.remove(name);
        }

'''
newbody = body[:pos] + insert + body[pos:]
t = t[:j] + newbody + t[k:]
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("inserted delayed leave notice")
