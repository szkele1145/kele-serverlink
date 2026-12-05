package com.kele.serverlink.system;

import com.kele.serverlink.config.YamlConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 配置检验（原版 {@code ConfigCheckSystem} 的等价实现）。
 *
 * <p>在**不重启**的前提下把常见的配置错误一次性指出来。校验项按「配错后
 * 会出现什么现象」挑选，而不是穷举所有键：
 * <ul>
 *   <li>连接方式非法 → 静默按 onebot 处理，用户以为连的是官方；</li>
 *   <li>onebot host/port 非法 → 无限重连且日志只有 connect failed；</li>
 *   <li>ws 模式缺 appid/secret → 连接器根本不启动；</li>
 *   <li>admin_ids 为空 → 所有管理命令都无人可用；</li>
 *   <li>监听群列表为空 → 不报错但「什么都不转发」（最容易误解成坏了）；</li>
 *   <li>投票通过率/超时越界 → 钳制后行为与预期不符。</li>
 * </ul>
 */
public final class ConfigChecker {

    private final YamlConfig config;

    public ConfigChecker(YamlConfig config) {
        this.config = config;
    }

    /** 一条校验结果。 */
    public record Issue(boolean fatal, String message) {
    }

    /**
     * 执行校验。
     *
     * @return 问题列表（空 = 没发现问题）
     */
    public List<Issue> check() {
        List<Issue> issues = new ArrayList<>();

        // ---- 连接方式 ----
        String rawType = config.getString("connector.QQ.connection.type", "");
        String type = rawType.trim().toLowerCase(Locale.ROOT);
        if (type.isEmpty()) {
            issues.add(new Issue(false, "connector.QQ.connection.type 为空，将按 onebot 处理"));
        } else if (!type.equals("onebot") && !type.equals("ws") && !type.equals("official")
                && !type.equals("ob11") && !type.equals("onebot11")) {
            issues.add(new Issue(true, "connector.QQ.connection.type 取值非法（'" + rawType
                    + "'），只接受 onebot / ws"));
        }

        boolean isOneBot = !type.equals("ws") && !type.equals("official");
        // 内置官方转接器（type=onebot + onebot.mode=embedded）走官方栈，
        // 需要的是 appid/secret 而不是 host/port
        boolean embedded = false;
        if (isOneBot) {
            String sub = config.getString("connector.QQ.connection.onebot.mode", "external")
                    .trim().toLowerCase(Locale.ROOT);
            embedded = sub.equals("embedded") || sub.equals("builtin") || sub.equals("built-in");
        }

        // ---- onebot 参数（外部服务端才需要 host/port）----
        if (isOneBot && !embedded) {
            String host = config.getString("connector.QQ.connection.host", "");
            if (host.isEmpty()) {
                issues.add(new Issue(true, "onebot 模式：connector.QQ.connection.host 为空"));
            }
            int port = config.getInt("connector.QQ.connection.port", 0);
            if (port <= 0 || port > 65535) {
                issues.add(new Issue(true, "onebot 模式：port 非法（" + port + "），应在 1-65535"));
            }
            String path = config.getString("connector.QQ.connection.path", "");
            if (path.isEmpty() || !path.startsWith("/")) {
                issues.add(new Issue(false, "onebot 模式：path 建议以 / 开头（当前 '" + path + "'）"));
            }
        }

        // ---- ws / 内置官方转接器的凭证 ----
        if (!isOneBot || embedded) {
            String appid = config.getString("connector.QQ.connection.official.appid", "");
            String secret = config.getString("connector.QQ.connection.official.secret", "");
            if (appid.isEmpty() || secret.isEmpty()) {
                issues.add(new Issue(true, "ws 模式：必须填写 official.appid 与 official.secret"));
            }
            int min = config.getInt("connector.QQ.connection.official.send_throttle_min", 0);
            int max = config.getInt("connector.QQ.connection.official.send_throttle_max", 0);
            if (min < 0) {
                issues.add(new Issue(false, "official.send_throttle_min 为负，将按 0 处理"));
            }
            if (max > 0 && min > max) {
                issues.add(new Issue(false, "official.send_throttle_min 大于 send_throttle_max，区间无效"));
            }
        }

        // ---- 权限 ----
        List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");
        List<String> adminGroups = config.getIdList("connector.QQ.permissions.admin_group_ids");
        if (admins.isEmpty() && adminGroups.isEmpty()) {
            issues.add(new Issue(true,
                    "admin_ids 与 admin_group_ids 都为空：没有任何人能执行管理命令"));
        }
        List<String> groups = config.getIdList("connector.QQ.permissions.group_ids");
        List<String> forward = config.getIdList("connector.QQ.permissions.forward_group_ids");
        List<String> notice = config.getIdList("connector.QQ.permissions.notice_forward_groups");
        if (groups.isEmpty() && forward.isEmpty() && notice.isEmpty()) {
            issues.add(new Issue(false,
                    "group_ids / forward_group_ids / notice_forward_groups 都为空："
                            + "所有群消息都会处理，但没有任何播报目标（看起来像「不转发」）"));
        }
        if (config.getBoolean("system.bound.whitelist_add_with_bound", false)) {
            issues.add(new Issue(false,
                    "whitelist_add_with_bound=true：绑定会自动加白，请确认这是预期行为"));
        }

        // ---- 投票 ----
        if (config.getBoolean("system.vote.enable", false)) {
            double pct = config.getDouble("system.vote.shutdown.required_percentage", 1.0);
            if (pct <= 0 || pct > 1) {
                issues.add(new Issue(false,
                        "vote.shutdown.required_percentage 应在 (0,1]，当前 " + pct + "（会被钳制）"));
            }
            int timeout = config.getInt("system.vote.shutdown.timeout", 300);
            if (timeout < 10) {
                issues.add(new Issue(false,
                        "vote.shutdown.timeout 小于 10 秒（会被钳到 10），投票几乎来不及"));
            }
            List<String> yes = config.getIdList("system.vote.keywords.yes");
            List<String> no = config.getIdList("system.vote.keywords.no");
            if (yes.isEmpty() || no.isEmpty()) {
                issues.add(new Issue(true, "投票关键词 yes/no 为空，无法表决"));
            }
        }

        // ---- 广播 / 告警 ----
        if (config.getBoolean("system.announce.enable", false)) {
            Object items = config.getRaw("system.announce.items", null);
            if (!(items instanceof List) || ((List<?>) items).isEmpty()) {
                issues.add(new Issue(false, "announce.enable=true 但 items 为空，不会广播任何内容"));
            }
        }
        if (config.getBoolean("system.lag_alert.enable", false)) {
            double tps = config.getDouble("system.lag_alert.tps_threshold", 15.0);
            if (tps <= 0 || tps > 20) {
                issues.add(new Issue(false,
                        "lag_alert.tps_threshold 应在 (0,20]，当前 " + tps + "（会被钳制）"));
            }
        }

        return issues;
    }

    /** 渲染成可读报告。 */
    public String report() {
        List<Issue> issues = check();
        if (issues.isEmpty()) {
            return "配置检验通过，未发现问题。";
        }
        StringBuilder sb = new StringBuilder("配置检验发现 ")
                .append(issues.size()).append(" 项：\n");
        int i = 1;
        for (Issue issue : issues) {
            sb.append(i++).append(". [").append(issue.fatal() ? "严重" : "提示").append("] ")
                    .append(issue.message()).append('\n');
        }
        long fatal = issues.stream().filter(Issue::fatal).count();
        sb.append('\n').append(fatal > 0 ? "有严重问题，请先修复。" : "没有严重问题。");
        return sb.toString().trim();
    }
}
