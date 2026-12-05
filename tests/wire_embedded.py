# -*- coding: utf-8 -*-
"""第三连接方式：type=onebot + onebot.mode=embedded（内置官方 QQbot 转接器）。

思路：复用现有官方栈（QQTokenManager/QQOfficialClient/QQOfficialWSClient），
只把「官方 dispatch」转换成 OneBot v11 事件，交给 onOneBotEvent —— 上层
onebot 逻辑（绑定/投票/关键词/命令）零改动复用，天然与外部 onebot 一致。
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
MAIN = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"
CFG = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"
CHK = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\ConfigChecker.java"


def edit(path, rules):
    t = io.open(path, encoding="utf-8").read()
    orig = t
    for old, new, why in rules:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != orig:
        io.open(path, "w", encoding="utf-8", newline="\n").write(t)
        print("  written:", path.split("\\")[-1])


# ---------------- 主类 ----------------
edit(MAIN, [
    # 字段
    ("""    /** 当前模式（onebot / ws）。 */
    private String mode = "onebot";""",
     """    /** 当前模式（onebot / ws）。 */
    private String mode = "onebot";
    /**
     * 是否使用**内置官方转接器**（type=onebot + onebot.mode=embedded）。
     *
     * <p>它复用 ws 的官方协议栈，但把官方事件**转成 OneBot v11 格式**再交给
     * {@link #onOneBotEvent} —— 这样绑定/投票/关键词/命令等 onebot 逻辑
     * 零改动复用，与「连外部 OneBot 服务端」的行为天然一致。
     */
    private boolean embeddedOneBot;""", "field"),

    # initConfig：解析子模式
    ("""        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        LOGGER.info("[Kele] 配置已加载：{}（连接方式={}）", configFile, mode);""",
     """        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        embeddedOneBot = false;
        if ("onebot".equals(mode)) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            if (sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in")) {
                // 内置官方转接器：复用 ws 的官方协议栈
                embeddedOneBot = true;
                mode = "ws";
            }
        }
        LOGGER.info("[Kele] 配置已加载：{}（连接方式={}{}）", configFile, mode,
                embeddedOneBot ? "，内置官方转接器" : "");""", "initConfig"),

    # reloadAll：同样解析
    ("""        String previousMode = mode;
        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        startConnector(previousMode);""",
     """        String previousMode = mode;
        mode = normalizeMode(config.getString("connector.QQ.connection.type", "onebot"));
        boolean previousEmbedded = embeddedOneBot;
        embeddedOneBot = false;
        if ("onebot".equals(mode)) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            if (sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in")) {
                embeddedOneBot = true;
                mode = "ws";
            }
        }
        if (embeddedOneBot != previousEmbedded) {
            // 子模式变化：必须重建官方栈（事件路由不同）
            previousMode = null;
        }
        startConnector(previousMode);""", "reloadAll"),

    # onWsDispatch：归一化之后插入 OneBot 事件转换
    ("""        String userId = userOpenid;
        if (idMapper != null && !isGroup) {
            userId = idMapper.toVirtualUser(userOpenid);
        }""",
     """        String userId = userOpenid;
        if (idMapper != null && !isGroup) {
            userId = idMapper.toVirtualUser(userOpenid);
        }

        // ---- 内置官方转接器：转成 OneBot v11 事件，走上层 onebot 逻辑 ----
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
        }""", "embedded dispatch"),

    # currentSelfId 在 embedded 下要能取到官方 bot id
    ("""    private String currentSelfId() {
        String cached = cachedSelfId;
        if (!cached.isEmpty()) {
            return cached;
        }
        if (gateway == null) {
            return "";
        }""",
     """    private String currentSelfId() {
        String cached = cachedSelfId;
        if (!cached.isEmpty()) {
            return cached;
        }
        if (gateway == null) {
            return "";
        }
        // 内置官方转接器：openid 形态的 bot 标识取不到真实 QQ 号，
        // 用配置里的 appid 作为 self_id（用于过滤自身消息）
        if (embeddedOneBot) {
            String appid = config.getString("connector.QQ.connection.official.appid", "");
            if (!appid.isEmpty()) {
                cachedSelfId = appid;
                return appid;
            }
        }""", "self id for embedded"),
])

# ---------------- 配置模板 ----------------
edit(CFG, [
    ("""      # ---------- 方式 A：OneBot（type: onebot 时生效） ----------
      # 在 NapCat / Lagrange / 任何 OneBot v11 实现里开启「正向 WebSocket 服务端」，
      # 然后把地址端口填到这里。本 mod 只**主动连出去**，不监听任何端口。""",
     """      # ---------- 方式 A：OneBot（type: onebot 时生效） ----------
      onebot:
        # external = 连外部 OneBot 服务端（NapCat / Lagrange / gensokyo 等）
        # embedded = 内置官方 QQbot 转接器（重写版 gensokyo：mod 自己连官方网关，
        #            把官方事件转成 OneBot v11 语义，**不需要任何外部程序**）
        #            选 embedded 时下面 host/port/token 不需要填，改填「方式 B」的 appid/secret
        mode: external
      # 在 NapCat / Lagrange / 任何 OneBot v11 实现里开启「正向 WebSocket 服务端」，
      # 然后把地址端口填到这里。本 mod 只**主动连出去**，不监听任何端口。""", "template onebot mode"),
])

# ---------------- 配置检验 ----------------
edit(CHK, [
    ("""        boolean isOneBot = !type.equals("ws") && !type.equals("official");""",
     """        boolean isOneBot = !type.equals("ws") && !type.equals("official");
        // 内置官方转接器（type=onebot + onebot.mode=embedded）走官方栈，
        // 需要的是 appid/secret 而不是 host/port
        boolean embedded = false;
        if (isOneBot) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            embedded = sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in");
        }""", "checker embedded flag"),

    ("""        // ---- onebot 参数 ----
        if (isOneBot) {""",
     """        // ---- onebot 参数（外部服务端才需要 host/port）----
        if (isOneBot && !embedded) {""", "checker skip host for embedded"),

    ("""        // ---- ws 凭证 ----
        if (!isOneBot) {""",
     """        // ---- ws / 内置官方转接器的凭证 ----
        if (!isOneBot || embedded) {""", "checker official creds"),
])

print("done")
