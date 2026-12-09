# -*- coding: utf-8 -*-
"""#mcdr 用真实在线玩家名伪造命令（绕过 MCDR 插件的玩家在线/权限检查）。

配置项 mcdr.use_online_player（默认 true）：
- true  → 用在线玩家列表里的第一个名字（MCDR 一定认他是玩家）
- false → 用 mcdr.executor_name（旧行为）
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"

t = io.open(P, encoding="utf-8").read()
o = t

old = '''        com.kele.serverlink.mc.ConsoleTee.rawOut()
                .println("[" + time + "] [Server thread/INFO]: <" + name + "> " + cmd);'''
new = '''        // **用真实在线玩家名**：MCDR 插件（如 QB）常检查「玩家是否真实
        // 在线 / 是否有权限」，伪造的机器人名 KeleBot 不在在线列表 →
        // 命令被忽略。用在线玩家名能让命令一定被 MCDR 接受。
        String execName = name;
        if (config.getBoolean("mcdr.use_online_player", true) && server != null) {
            java.util.List<String> online =
                    com.kele.serverlink.mc.ServerQuery.onlinePlayers(server);
            if (!online.isEmpty()) {
                execName = online.get(0);
                LOGGER.info("[MCDR] 用在线玩家 {} 的名义执行（绕过插件在线检查）", execName);
            }
        }
        com.kele.serverlink.mc.ConsoleTee.rawOut()
                .println("[" + time + "] [Server thread/INFO]: <" + execName + "> " + cmd);'''
assert old in t, 'anchor'
t = t.replace(old, new, 1)
io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("ok: use online player")

# 配置模板
p2 = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"
t2 = io.open(p2, encoding="utf-8").read()
old2 = '''                "    executor_name: KeleBot           # 伪造的玩家名（需在 MCDR 权限里给 admin）",'''
if old2 in t2:
    new2 = old2 + '''
                "    use_online_player: true          # 用真实在线玩家名执行命令（绕过插件的在线检查）",'''
    t2 = t2.replace(old2, new2, 1)
    io.open(p2, "w", encoding="utf-8", newline="\n").write(t2)
    print("ok: config template")
else:
    print("MISS config anchor")
