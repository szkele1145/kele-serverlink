# -*- coding: utf-8 -*-
"""把复制的 KeleServerLinkMod.java 改造成平台无关的 ServerLinkCore.java。

一次性脚本：读入 common/.../core/ServerLinkCore.java（当前是原样复制），
做精确替换，写出改造后的版本。重复运行结果幂等（检测已改造则跳过）。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\common\src\main\java\com\kele\serverlink\core\ServerLinkCore.java"
t = io.open(P, encoding="utf-8").read()

if "class ServerLinkCore" in t and "net.neoforged" not in t:
    print("already converted, skip")
    sys.exit(0)

repls = [
    # --- 包名 / 类名 / 注解 ---
    ("package com.kele.serverlink;", "package com.kele.serverlink.core;"),
    ("@Mod(KeleServerLinkMod.MODID)\npublic class KeleServerLinkMod {",
     "/**\n"
     " * 平台无关的业务核心。三个平台入口（NeoForge/Forge/Fabric）各自订阅事件，\n"
     " * 把事件数据抽成普通参数调用这里的方法 —— 保证三平台功能完全一致。\n"
     " */\n"
     "public class ServerLinkCore {"),
    # --- 去掉平台专属 import ---
    ("import net.neoforged.bus.api.IEventBus;\n", ""),
    ("import net.neoforged.fml.common.Mod;\n", ""),
    ("import net.neoforged.neoforge.common.NeoForge;\n", ""),
    ("import net.neoforged.neoforge.event.RegisterCommandsEvent;\n", ""),
    ("import net.neoforged.neoforge.event.ServerChatEvent;\n", ""),
    ("import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;\n", ""),
    ("import net.neoforged.neoforge.event.entity.player.AdvancementEvent;\n", ""),
    ("import net.neoforged.neoforge.event.entity.player.PlayerEvent;\n", ""),
    ("import net.neoforged.neoforge.event.server.ServerStartedEvent;\n", ""),
    ("import net.neoforged.neoforge.event.server.ServerStoppingEvent;\n", ""),
    # --- MODID 常量保留（入口会引用），但改为静态导入无关 ---
    # --- 构造器：去掉事件注册，改为无参 + init() ---
    ("    public KeleServerLinkMod(IEventBus modBus) {\n"
     "        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onServerStarted);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onServerStopping);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onServerChat);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onPlayerLogin);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onPlayerLogout);\n"
     "        // 必须注册**具体子类**：AdvancementEvent 是抽象类，NeoForge 运行时\n"
     "        // 对抽象事件类直接抛 IllegalArgumentException（真机验证抓到的，\n"
     "        // 编译期无法发现 —— 泛型擦除后 addListener 只看 lambda 参数类型）\n"
     "        NeoForge.EVENT_BUS.addListener(this::onAdvancementEarn);\n"
     "        NeoForge.EVENT_BUS.addListener(this::onLivingDeath);\n"
     "        LOGGER.info(Lang.t(\"k.589d8ac269\"));\n"
     "    }",
     "    public ServerLinkCore() {\n"
     "    }\n"
     "\n"
     "    /** 平台入口在订阅完事件后调用（日志 + 确保 McBridge 已注入）。 */\n"
     "    public void init() {\n"
     "        McBridge.get();  // 缺注入立即失败，便于定位\n"
     "        LOGGER.info(Lang.t(\"k.589d8ac269\"));\n"
     "    }"),
    # --- 生命周期：事件对象 → MinecraftServer ---
    ("    private void onServerStarted(ServerStartedEvent event) {\n"
     "        MinecraftServer server = event.getServer();",
     "    public void onServerStarted(MinecraftServer server) {"),
    ("    private void onServerStopping(ServerStoppingEvent event) {",
     "    public void onServerStopping() {"),
    # --- 版本差异：getServerDirectory() → McBridge.get().dataDir() ---
    ("serverInstance.getServerDirectory()\n                .resolve(\"config\").resolve(\"keleserverlink\")",
     "McBridge.get().dataDir(serverInstance).resolve(\"config\").resolve(\"keleserverlink\")"),
    ("server.getServerDirectory().resolve(\"config\").resolve(\"keleserverlink\")",
     "McBridge.get().dataDir(server).resolve(\"config\").resolve(\"keleserverlink\")"),
    ("idMapper = new IdMapper(serverInstance.getServerDirectory()\n                .resolve(\"config\")",
     "idMapper = new IdMapper(McBridge.get().dataDir(serverInstance).resolve(\"config\")"),
    # --- 聊天：事件 → 参数 ---
    ("    private void onServerChat(ServerChatEvent event) {",
     "    public void onServerChat(String rawText, String senderName) {"),
    ("        ServerPlayer player = event.getPlayer();\n"
     "        String text = event.getRawText();",
     "        String text = rawText;"),
    ("        String senderName = player.getGameProfile().getName();\n"
     "        if (playerStats != null) {",
     "        if (playerStats != null) {"),
    # --- 玩家进出：事件 → 玩家名 ---
    ("    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {\n"
     "        ServerPlayer player = (ServerPlayer) event.getEntity();",
     "    public void onPlayerLogin(String playerName) {"),
    ("        String onlineName = player.getGameProfile().getName();",
     "        String onlineName = playerName;"),
    ("        String name = player.getGameProfile().getName();\n"
     "        if (isBotPlayer(name)) {\n"
     "            return; // 假人（Carpet /bot 等）不播报，避免刷群",
     "        String name = playerName;\n"
     "        if (isBotPlayer(name)) {\n"
     "            return; // 假人（Carpet /bot 等）不播报，避免刷群"),
    ("    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {\n"
     "        ServerPlayer player = (ServerPlayer) event.getEntity();",
     "    public void onPlayerLogout(String playerName) {"),
    ("        String offlineName = player.getGameProfile().getName();",
     "        String offlineName = playerName;"),
    ("        String name = player.getGameProfile().getName();\n"
     "        if (isBotPlayer(name)) {\n"
     "            return;\n"
     "        }\n"
     "                // ---- 延迟离开播报",
     "        String name = playerName;\n"
     "        if (isBotPlayer(name)) {\n"
     "            return;\n"
     "        }\n"
     "                // ---- 延迟离开播报"),
    # --- 成就/死亡：事件 → 委托给 Broadcaster 的新方法（字符串） ---
    ("    private void onAdvancementEarn(AdvancementEvent.AdvancementEarnEvent event) {\n"
     "        if (gameEventBroadcaster == null) {\n"
     "            return;\n"
     "        }\n"
     "        String name = event.getEntity().getGameProfile().getName();\n"
     "        if (isBotPlayer(name)) {\n"
     "            return;\n"
     "        }\n"
     "        gameEventBroadcaster.onAdvancement(event);\n"
     "    }",
     "    public void onAdvancement(String playerName, String title, String namespace) {\n"
     "        if (gameEventBroadcaster == null) {\n"
     "            return;\n"
     "        }\n"
     "        if (isBotPlayer(playerName)) {\n"
     "            return;\n"
     "        }\n"
     "        gameEventBroadcaster.onAdvancementData(playerName, title, namespace);\n"
     "    }"),
    ("    private void onLivingDeath(LivingDeathEvent event) {\n"
     "        if (gameEventBroadcaster == null) {\n"
     "            return;\n"
     "        }\n"
     "        if (!(event.getEntity() instanceof ServerPlayer player)) {\n"
     "            return;\n"
     "        }\n"
     "        String name = player.getGameProfile().getName();\n"
     "        if (playerStats != null) {\n"
     "            playerStats.incDeaths(name);\n"
     "        }\n"
     "        if (isBotPlayer(name)) {\n"
     "            return;\n"
     "        }\n"
     "        gameEventBroadcaster.onDeath(event);\n"
     "    }",
     "    public void onDeath(String playerName, String deathMessage) {\n"
     "        if (gameEventBroadcaster == null) {\n"
     "            return;\n"
     "        }\n"
     "        if (playerStats != null) {\n"
     "            playerStats.incDeaths(playerName);\n"
     "        }\n"
     "        if (isBotPlayer(playerName)) {\n"
     "            return;\n"
     "        }\n"
     "        gameEventBroadcaster.onDeathData(playerName, deathMessage);\n"
     "    }"),
    # --- 命令注册：事件 → Dispatcher ---
    ("    private void onRegisterCommands(RegisterCommandsEvent event) {",
     "    public void onRegisterCommands(com.mojang.brigadier.CommandDispatcher"
     "<net.minecraft.commands.CommandSourceStack> dispatcher) {"),
]

missing = []
for old, new in repls:
    if old not in t:
        missing.append(old[:80].replace("\n", "\\n"))
        continue
    t = t.replace(old, new, 1)

# 命令注册尾部：event.getDispatcher() → dispatcher
t = t.replace("event.getDispatcher().register(root);", "dispatcher.register(root);")
# 其它可能残留的 event. 引用（命令体内）
t = t.replace("RegisterCommandsEvent event", "CommandDispatcher<CommandSourceStack> dispatcher")

io.open(P, "w", encoding="utf-8").write(t)
print("missing patterns:", len(missing))
for m in missing:
    print("  MISS:", m)
# 校验
rest = [l.strip() for l in t.splitlines() if any(k in l for k in
        ["net.neoforged", "ServerChatEvent", "LivingDeathEvent", "AdvancementEvent",
         "PlayerEvent", "ServerStartedEvent", "ServerStoppingEvent", "getServerDirectory"])]
print("remaining platform refs:", len(rest))
for r in rest[:20]:
    print("  ", r[:120])
