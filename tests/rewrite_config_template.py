# -*- coding: utf-8 -*-
"""重写默认配置模板：每项都带注释（懒人版——照抄改一行就能用）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\config\YamlConfig.java"

TEMPLATE = [
    "# kele's ServerLink —— QQ ⇄ Minecraft 双向互通",
    "#",
    "# 只需要改一处就能用：",
    "#   用 OneBot（推荐，NapCat / Lagrange 等）→ 改下面「方式 A」的 host/port/token",
    "#   用 QQ 官方机器人                      → 改下面「方式 B」的 appid/secret，并把 type 改成 ws",
    "#",
    "# 本文件与 keleserverlink.log 都在 config/keleserverlink/ 下；",
    "# 改完可在游戏内 /kele 重载配置 热重载（也可在群里发 #重载配置）。",
    "",
    "Kele:",
    "  command_prefix: \"#\"      # 群内命令前缀，例如 #绑定、#帮助",
    "  group_admin: false       # true = 群内只有管理员能发命令（普通群员只能 #帮助 / #klsl）",
    "  show_message_in_console: false  # true = 把 QQ 消息也打印到服务器控制台",
    "",
    "connector:",
    "  QQ:",
    "    source_name: \"QQ\"      # 显示在游戏内的来源名（会出现在转发前缀里）",
    "    enable: true           # false = 完全不连 QQ（游戏内聊天也不往 QQ 发）",
    "    enable_receive: true   # 是否接收 QQ 消息",
    "    enable_send: true      # 游戏内聊天是否往 QQ 发",
    "",
    "    connection:",
    "      # ================= 连接方式（二选一） =================",
    "      # onebot = 连你自己跑的 OneBot 服务端（推荐，能得到真实 QQ 号）",
    "      # ws     = 直连 QQ 官方开放平台（需要官方机器人 AppID/Secret）",
    "      type: onebot",
    "",
    "      # ---------- 方式 A：OneBot（type: onebot 时生效） ----------",
    "      # 在 NapCat / Lagrange / 任何 OneBot v11 实现里开启「正向 WebSocket 服务端」，",
    "      # 然后把地址端口填到这里。本 mod 只**主动连出去**，不监听任何端口。",
    "      host: 127.0.0.1      # OneBot 服务端地址（同机就是 127.0.0.1）",
    "      port: 15630          # OneBot 服务端的 WS 端口",
    "      path: \"/ws\"          # WS 路径，多数实现是 /ws",
    "      use_ssl: false       # 服务端是 wss 时改 true",
    "      token: \"\"            # OneBot 服务端设了 token 就必须填一致；没设留空",
    "      reconnect: 5         # 断线重连初始间隔（秒），失败会退避到最多 60 秒",
    "",
    "      # ---------- 方式 B：QQ 官方（type: ws 时生效） ----------",
    "      official:",
    "        appid: \"\"            # 官方机器人的 AppID",
    "        secret: \"\"           # 官方机器人的 AppSecret",
    "        send_throttle_min: 0.5   # 发送节流下限（秒，避免触发官方频率限制）",
    "        send_throttle_max: 1.5   # 发送节流上限",
    "        cache_attachments: true  # 缓存图片附件（官方链接会过期）",
    "        intents:                 # 订阅哪些事件（按你的机器人权限开）",
    "          group_at_messages: true   # 群里 @机器人 的消息（最常用）",
    "          c2c_messages: false       # 好友私聊",
    "          direct_message: false     # 频道私信",
    "          guild_messages: false     # 频道消息",
    "          interaction: false        # 交互事件（按钮等）",
    "",
    "    permissions:",
    "      # 管理员 QQ 号（能用 #执行 / #重载配置 / #违禁词 等）",
    "      admin_ids:",
    "        -",
    "      # 这些群里的**所有人**都算管理员（谨慎使用）",
    "      admin_group_ids:",
    "        -",
    "      # 要监听的 QQ 群号：留空 = 所有群都处理；填了就只处理这些群",
    "      group_ids:",
    "        -",
    "      # 游戏内聊天转发到哪些群：留空 = 用上面的 group_ids",
    "      forward_group_ids:",
    "        -",
    "      # 进出/成就/死亡等通知发到哪些群：留空 = 依次回退 forward_group_ids → group_ids",
    "      notice_forward_groups:",
    "        -",
    "      friend_is_admin: false   # true = 私聊机器人的人也当管理员（仅限私聊）",
    "      # 给群起个好记的名字（游戏内显示用），群号: 群名",
    "      custom_group_name:",
    "        # \"123456\": 我的生存服群",
    "",
    "    # 游戏内聊天 → QQ 的格式模板（按权重随机选一条；{display_name}={source_name}，{sender}=玩家名）",
    "    chat_templates:",
    "      - \"({display_name}) {sender}: \": 1",
    "      - \"[{display_name}] {sender}: \": 1",
    "      - \"{display_name} | {sender} 说：\": 1",
    "      - \"{display_name} 的 {sender} : \": 1",
    "",
    "    others:",
    "      forward_other_bot: false  # true = 也转发其他机器人发的消息（默认过滤，防回声死循环）",
    "      recall_notice: true       # 群消息撤回时在游戏内提示（仅 onebot 模式）",
    "      change_group_card: true   # 绑定时是否修改群名片",
    "",
    "  minecraft:",
    "    source_name: \"Minecraft\"  # 显示在 QQ 里的来源名",
    "    enable: true               # false = 不往游戏里注入任何 QQ 消息",
    "    enable_receive: true       # 是否接收转发进游戏",
    "    enable_send: true          # 游戏内聊天是否往外发",
    "",
    "    native_chat:",
    "      enable: true             # false = 完全不注入游戏聊天框",
    "      show_group_prefix: true  # 是否显示「[群名]」前缀",
    "      prefix_color: \"\"          # 前缀颜色，如 gold / aqua / \"#FFAA00\"，留空用默认",
    "",
    "    mc_achievement: true       # 成就播报到 QQ",
    "    mc_death: true             # 死亡播报到 QQ",
    "    player_join_notice: true   # 玩家进服播报",
    "    player_left_notice: true   # 玩家退服播报",
    "    bot_join_notice: true      # 假人（机器人）进服是否播报",
    "    bot_left_notice: true      # 假人退服是否播报",
    "    player_notice_cooldown: 0  # 进出播报冷却（秒）：>0 时延迟播报，闪退/重连不刷屏",
    "    server_start_notice: true  # 开服通知",
    "    server_stop_notice: true   # 关服通知",
    "",
    "    chat_image: false          # true = QQ 图片转 CICode（需客户端装 ChatImage 等能解析的 mod）",
    "    image_previewer: false     # true = 用 ImagePreview 的 [img] 格式（兼容该类客户端）",
    "",
    "    bot_names_pattern:         # 匹配这些名字的当成假人，不播报进出",
    "      - \".*bot.*\"",
    "",
    "system:",
    "  bound_notice:               # 群里有人发言但没绑定时提示他绑定",
    "    enable: false",
    "    exclude_ids:              # 这些 QQ 的消息完全忽略（如 Q群管家）",
    "      -",
    "  config_check:               # 允许 #配置检验",
    "    enable: true",
    "  startup_command:            # 开服自动执行的服务器命令（按顺序）",
    "    enable: false",
    "    commands:",
    "      # - \"gamerule keepInventory true\"",
    "      # - \"difficulty normal\"",
    "  ban_words:",
    "    enable: false             # true = 启用违禁词拦截（命中不进游戏）",
    "  bound:",
    "    enable: true              # 绑定系统总开关",
    "    max_bedrock_bound: 1      # 每个 QQ 最多绑几个基岩版 ID",
    "    max_java_bound: 1         # 每个 QQ 最多绑几个 Java 版 ID",
    "    whitelist_add_with_bound: false   # 绑定时自动加白名单",
    "    whitelist_remove_with_leave: true # 解绑时自动移出白名单",
    "    player_name_pattern: \"\"   # 游戏 ID 允许的正则，留空不校验",
    "  key_words:",
    "    enable: true              # 关键词自动回复",
    "  todo:",
    "    enable: true              # 群内待办",
    "  announce:",
    "    enable: false             # 定时广播",
    "    groups:                   # 发到哪些群（留空 = notice→forward→group 回退）",
    "      -",
    "    items:                    # 每条广播：间隔秒数 + 内容（{online}/{max} 会替换）",
    "      # - interval: 1800",
    "      #   message: \"服务器在线 {online}/{max} 人，欢迎加入！\"",
    "  lag_alert:",
    "    enable: false             # 卡顿告警",
    "    tps_threshold: 15         # TPS 低于该值算卡顿",
    "    sustain_seconds: 10       # 连续多少秒才告警",
    "    cooldown_seconds: 300     # 告警冷却",
    "    groups:                   # 告警发到哪些群（留空同上回退）",
    "      -",
    "  vote:",
    "    enable: false             # 投票系统（群里发「关服」发起）",
    "    keywords:",
    "      yes: [\"111\", \"同意\", \"赞成\", \"yes\"]",
    "      no: [\"222\", \"反对\", \"拒绝\", \"no\"]",
    "      withdraw: [\"弃票\", \"撤回\", \"abstain\", \"withdraw\"]",
    "      delete: [\"删除投票\", \"delete_vote\"]",
    "    shutdown:                 # 关服投票（内置类型）",
    "      enable: true",
    "      required_percentage: 1.0   # 通过所需同意比例（1.0 = 全员同意）",
    "      timeout: 300               # 超时秒数",
    "      keywords:",
    "        start: [\"关服\", \"关闭服务器\", \"shutdown\"]",
    "        consult: [\"要不要关服\", \"坏了坏了\"]",
    "",
]


def java_line(s):
    """把一行 YAML 转成 Java 字符串字面量（处理引号与反斜杠）。"""
    return '                "' + s.replace("\\", "\\\\").replace('"', '\\"') + '",'


lines = [java_line(s) for s in TEMPLATE]
body = "\n".join(lines)
method = (
    "    /**\n"
    "     * 默认配置文本（懒人版：每一项都带注释，照抄改一行即可）。\n"
    "     *\n"
    "     * <p>段名 {@code Kele}。改动模板时**必须**同步 {@code ConfigChecker}\n"
    "     * 的校验项，否则会出现「模板里有、校验没有」或反之的不一致。\n"
    "     */\n"
    "    public static String defaultConfigYaml() {\n"
    "        return String.join(\"\\n\",\n"
    + body + "\n"
    "                \"\");\n"
    "    }\n"
)

p = P
t = io.open(p, encoding="utf-8").read()
start = t.find("    public static String defaultConfigYaml() {")
if start < 0:
    print("method not found")
    raise SystemExit(1)
# 回退到方法前的 javadoc 起点
doc = t.rfind("    /**", 0, start)
end = t.find("\n    }\n", start)
end = end + len("\n    }\n")
t = t[:doc] + method + t[end:]
io.open(p, "w", encoding="utf-8", newline="\n").write(t)
print("config template rewritten, lines:", len(TEMPLATE))
