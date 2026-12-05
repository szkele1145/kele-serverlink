# -*- coding: utf-8 -*-
"""热重载修复：官方凭证变化要重建连接器 + 重载后状态提示。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\KeleServerLinkMod.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 记录上次生效的官方凭证
rep("""    /** 内置官方转接器实例（embeddedOneBot 时非空）。 */
    private EmbeddedGensokyo embeddedGensokyo;""",
    """    /** 内置官方转接器实例（embeddedOneBot 时非空）。 */
    private EmbeddedGensokyo embeddedGensokyo;
    /** 上次实际生效的官方凭证（热重载时判断是否要重建连接器）。 */
    private String lastOfficialAppid = "";
    private String lastOfficialSecret = "";
    private boolean lastOfficialSandbox;""", "fields")

# 2) startWsMode 成功创建后记录
rep("""        wsApi = new QQOfficialClient(wsTokenManager, wsReplyPool, apiBase);""",
    """        wsApi = new QQOfficialClient(wsTokenManager, wsReplyPool, apiBase);
        lastOfficialAppid = appid;
        lastOfficialSecret = secret;
        lastOfficialSandbox = useSandbox;""", "record official params")

# 3) startConnector 复用判断里加入凭证变化检测
rep("""            if (oneBotConnectionParamsChanged()) {
                LOGGER.info("[Kele] 连接参数已变化，重建连接器");
                modeChanged = true;
            } else {
                LOGGER.info("[Kele] 连接模式与参数均未变（{}），复用现有连接器", mode);
            }""",
    """            if (oneBotConnectionParamsChanged()) {
                LOGGER.info("[Kele] OneBot 连接参数已变化，重建连接器");
                modeChanged = true;
            } else if (officialParamsChanged()) {
                // 用户补填 appid/secret 后热重载：必须重建，否则一直用旧的
                // 「未配置」状态（真机验证：reload 后 status 仍显示未连接）
                LOGGER.info("[Kele] 官方凭证已变化，重建连接器");
                modeChanged = true;
            } else if (gateway != null && !gateway.isConnected()) {
                // 连接器存在但没连上（凭证曾缺失/网络故障）：重载时给一次重连机会
                LOGGER.info("[Kele] 当前连接器未连接，重载后重建");
                modeChanged = true;
            } else {
                LOGGER.info("[Kele] 连接模式与参数均未变（{}），复用现有连接器", mode);
            }""", "official params changed check")

# 4) 新增判定方法（放在 oneBotConnectionParamsChanged 之后）
rep("""    /** 按配置启动连接器。 */
    private void startConnector() {""",
    """    /**
     * 官方凭证（appid / secret / 沙箱开关）相对上次生效值是否变化。
     *
     * <p>热重载必须能感知这个：用户首次启动常常还没填 appid，之后补填再
     * 重载 —— 若只比 OneBot 参数就会判定「没变」而复用旧连接器，永远连不上。
     */
    private boolean officialParamsChanged() {
        String appid = config.getString("connector.QQ.connection.official.appid", "");
        String secret = config.getString("connector.QQ.connection.official.secret", "");
        boolean sandbox = config.getBoolean("connector.QQ.connection.official.use_sandbox", false);
        boolean changed = !appid.equals(lastOfficialAppid)
                || !secret.equals(lastOfficialSecret)
                || sandbox != lastOfficialSandbox;
        if (changed) {
            LOGGER.info("[Kele] 官方凭证变化：appid {} -> {}",
                    lastOfficialAppid.isEmpty() ? "(空)" : "(已填)",
                    appid.isEmpty() ? "(空)" : "(已填)");
        }
        return changed;
    }

    /** 按配置启动连接器。 */
    private void startConnector() {""", "officialParamsChanged method")

# 5) reloadAll 结束后检查连接状态
rep("""        LOGGER.info("[Kele] 配置已热重载（连接方式={}）", mode);""",
    """        LOGGER.info("[Kele] 配置已热重载（连接方式={}）", mode);
        if (gateway == null) {
            LOGGER.warn("[Kele] 重载后连接器未建立 —— 请检查配置："
                    + ("appid/secret 是否填写" + "" if "ws".equals(mode) else "host/port 是否正确"));
        } else if (!gateway.isConnected()) {
            LOGGER.warn("[Kele] 重载后连接器尚未连上（会自行重试）；持续失败请看 keleserverlink.log");
        }""", "reload status hint")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
