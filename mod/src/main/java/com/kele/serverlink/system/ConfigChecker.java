package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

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
            issues.add(new Issue(false, Lang.t("k.9e2cbb03ad")));
        } else if (!type.equals("onebot") && !type.equals("ws") && !type.equals("official")
                && !type.equals("ob11") && !type.equals("onebot11")) {
            issues.add(new Issue(true, Lang.t("k.601afcad09") + rawType
                    + Lang.t("k.f54f09e455")));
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
                issues.add(new Issue(true, Lang.t("k.bc250e8141")));
            }
            int port = config.getInt("connector.QQ.connection.port", 0);
            if (port <= 0 || port > 65535) {
                issues.add(new Issue(true, Lang.t("k.26ad7bcba8") + port + Lang.t("k.31aaa38928")));
            }
            String path = config.getString("connector.QQ.connection.path", "");
            if (path.isEmpty() || !path.startsWith("/")) {
                issues.add(new Issue(false, Lang.t("k.8b41072a74") + path + "'）"));
            }
        }

        // ---- ws / 内置官方转接器的凭证 ----
        if (!isOneBot || embedded) {
            String appid = config.getString("connector.QQ.connection.official.appid", "");
            String secret = config.getString("connector.QQ.connection.official.secret", "");
            if (appid.isEmpty() || secret.isEmpty()) {
                issues.add(new Issue(true, Lang.t("k.6a94052bf1")));
            }
            int min = config.getInt("connector.QQ.connection.official.send_throttle_min", 0);
            int max = config.getInt("connector.QQ.connection.official.send_throttle_max", 0);
            if (min < 0) {
                issues.add(new Issue(false, Lang.t("k.ed41c64e98")));
            }
            if (max > 0 && min > max) {
                issues.add(new Issue(false, Lang.t("k.a04dc2c831")));
            }
        }

        // ---- 权限 ----
        List<String> admins = config.getIdList("connector.QQ.permissions.admin_ids");
        List<String> adminGroups = config.getIdList("connector.QQ.permissions.admin_group_ids");
        if (admins.isEmpty() && adminGroups.isEmpty()) {
            issues.add(new Issue(true,
                    Lang.t("k.c3241b5af7")));
        }
        List<String> groups = config.getIdList("connector.QQ.permissions.group_ids");
        List<String> forward = config.getIdList("connector.QQ.permissions.forward_group_ids");
        List<String> notice = config.getIdList("connector.QQ.permissions.notice_forward_groups");
        if (groups.isEmpty() && forward.isEmpty() && notice.isEmpty()) {
            issues.add(new Issue(false,
                    Lang.t("k.12e42ba3e3")
                            + Lang.t("k.9e8fd4759a")));
        }
        if (config.getBoolean("system.bound.whitelist_add_with_bound", false)) {
            issues.add(new Issue(false,
                    Lang.t("k.0f2b5e100e")));
        }

        // ---- 投票 ----
        if (config.getBoolean("system.vote.enable", false)) {
            double pct = config.getDouble("system.vote.shutdown.required_percentage", 1.0);
            if (pct <= 0 || pct > 1) {
                issues.add(new Issue(false,
                        Lang.t("k.7019f946be") + pct + Lang.t("k.31e16f534f")));
            }
            int timeout = config.getInt("system.vote.shutdown.timeout", 300);
            if (timeout < 10) {
                issues.add(new Issue(false,
                        Lang.t("k.57b0185ee5")));
            }
            List<String> yes = config.getIdList("system.vote.keywords.yes");
            List<String> no = config.getIdList("system.vote.keywords.no");
            if (yes.isEmpty() || no.isEmpty()) {
                issues.add(new Issue(true, Lang.t("k.b1b2303a2f")));
            }
        }

        // ---- 广播 / 告警 ----
        if (config.getBoolean("system.announce.enable", false)) {
            Object items = config.getRaw("system.announce.items", null);
            if (!(items instanceof List) || ((List<?>) items).isEmpty()) {
                issues.add(new Issue(false, Lang.t("k.b28ddff796")));
            }
        }
        if (config.getBoolean("system.lag_alert.enable", false)) {
            double tps = config.getDouble("system.lag_alert.tps_threshold", 15.0);
            if (tps <= 0 || tps > 20) {
                issues.add(new Issue(false,
                        Lang.t("k.80f68cb0db") + tps + Lang.t("k.31e16f534f")));
            }
        }

        return issues;
    }

    /** 渲染成可读报告。 */
    public String report() {
        List<Issue> issues = check();
        if (issues.isEmpty()) {
            return Lang.t("k.a857b26ea3");
        }
        StringBuilder sb = new StringBuilder(Lang.t("k.f9af7985dc"))
                .append(issues.size()).append(Lang.t("k.43dd354880"));
        int i = 1;
        for (Issue issue : issues) {
            sb.append(i++).append(". [").append(issue.fatal() ? Lang.t("k.096f90a0a6") : Lang.t("k.314f1f5ec8")).append("] ")
                    .append(issue.message()).append('\n');
        }
        long fatal = issues.stream().filter(Issue::fatal).count();
        sb.append('\n').append(fatal > 0 ? Lang.t("k.6c3a86e259") : Lang.t("k.a9af0e1f47"));
        return sb.toString().trim();
    }
}
