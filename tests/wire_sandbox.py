# -*- coding: utf-8 -*-
"""给官方 API 客户端加沙箱环境支持（未发布机器人只能用 sandbox 域名）。"""
import io
import re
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


# ---------- QQOfficialClient：API_BASE 实例化 + 沙箱 ----------
edit(r"ws\QQOfficialClient.java", [
    ('private static final String API_BASE = "https://api.sgroup.qq.com";',
     '''/** 生产环境 API 域名。 */
    public static final String API_BASE_PROD = "https://api.sgroup.qq.com";
    /**
     * 沙箱环境 API 域名。
     *
     * <p><b>未发布的机器人只能用这个</b>：官方后台「开发设置 → 沙箱配置」里
     * 指定测试群后，只有沙箱域名才会推送事件、才允许发消息。用生产域名
     * 的典型现象就是：token 能拿到、WS 能连、但收不到事件、60 秒被踢
     * （群里 @ 机器人还会提示「服务异常」）。
     */
    public static final String API_BASE_SANDBOX = "https://sandbox.api.sgroup.qq.com";''',
     "api base constants"),

    ("""    private final QQTokenManager tokenManager;
    private final QQReplyPool replyPool;
    private final HttpClient http;
    private final int timeoutSeconds;

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool) {
        this(tokenManager, replyPool, 15);
    }

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool, int timeoutSeconds) {
        this.tokenManager = tokenManager;
        this.replyPool = replyPool;
        this.timeoutSeconds = timeoutSeconds;""",
     """    private final QQTokenManager tokenManager;
    private final QQReplyPool replyPool;
    private final HttpClient http;
    private final int timeoutSeconds;
    /** API 域名（生产 / 沙箱）。 */
    private final String apiBase;

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool) {
        this(tokenManager, replyPool, API_BASE_PROD, 15);
    }

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool, int timeoutSeconds) {
        this(tokenManager, replyPool, API_BASE_PROD, timeoutSeconds);
    }

    /**
     * @param apiBase {@link #API_BASE_PROD} 或 {@link #API_BASE_SANDBOX}
     */
    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool, String apiBase) {
        this(tokenManager, replyPool, apiBase, 15);
    }

    public QQOfficialClient(QQTokenManager tokenManager, QQReplyPool replyPool,
                            String apiBase, int timeoutSeconds) {
        this.tokenManager = tokenManager;
        this.replyPool = replyPool;
        this.apiBase = apiBase == null || apiBase.isEmpty() ? API_BASE_PROD : apiBase;
        this.timeoutSeconds = timeoutSeconds;""", "ctor with api base"),
])

# 替换所有 API_BASE 使用为 apiBase（避免误伤刚定义的两个常量）
p = BASE + r"\ws\QQOfficialClient.java"
t = io.open(p, encoding="utf-8").read()
# 只替换 " + API_BASE" 和 "API_BASE +" 这类拼接用法
t2 = re.sub(r'(?<![_\w])API_BASE(?![_\w])', 'apiBase', t)
# 修复误伤：常量定义处变回常量名
t2 = t2.replace('public static final String apiBase_PROD', 'public static final String API_BASE_PROD')
t2 = t2.replace('public static final String apiBase_SANDBOX', 'public static final String API_BASE_SANDBOX')
t2 = t2.replace('apiBase_PROD, 15', 'API_BASE_PROD, 15')
t2 = t2.replace('apiBase_PROD, timeoutSeconds', 'API_BASE_PROD, timeoutSeconds')
t2 = t2.replace('API_BASE_SANDBOX 或', 'API_BASE_SANDBOX 或')
t2 = t2.replace('{@link #apiBase_PROD}', '{@link #API_BASE_PROD}')
t2 = t2.replace('{@link #apiBase_SANDBOX}', '{@link #API_BASE_SANDBOX}')
if t2 != t:
    io.open(p, "w", encoding="utf-8", newline="\n").write(t2)
    print("  ok: API_BASE -> apiBase")

# ---------- 主类：按配置选域名 ----------
edit(r"KeleServerLinkMod.java", [
    ("""        wsTokenManager = new QQTokenManager(appid, secret);
        wsReplyPool = new QQReplyPool();
        wsApi = new QQOfficialClient(wsTokenManager, wsReplyPool);""",
     """        wsTokenManager = new QQTokenManager(appid, secret);
        wsReplyPool = new QQReplyPool();
        // 沙箱环境：未发布的机器人必须用 sandbox 域名，否则收不到事件
        boolean useSandbox = config.getBoolean("connector.QQ.connection.official.use_sandbox", false);
        String apiBase = useSandbox
                ? QQOfficialClient.API_BASE_SANDBOX : QQOfficialClient.API_BASE_PROD;
        if (useSandbox) {
            LOGGER.info("[Kele] 使用沙箱环境（未发布机器人必须开这个）");
        }
        wsApi = new QQOfficialClient(wsTokenManager, wsReplyPool, apiBase);""",
     "sandbox base"),
])

# ---------- 配置模板 ----------
edit(r"config\YamlConfig.java", [
    ('''                "      official:",
                "        appid: \\"\\"            # 官方机器人的 AppID",''',
     '''                "      official:",
                "        use_sandbox: false    # 机器人未发布时必须设 true（用 sandbox 域名，否则收不到事件）",
                "        appid: \\"\\"            # 官方机器人的 AppID",''',
     "template use_sandbox"),
])

print("done")
