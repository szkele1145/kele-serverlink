package com.kele.serverlink.system;

import com.kele.serverlink.util.Lang;

import com.kele.serverlink.util.KeleFileLog;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 群内「添加定时广播」的交互向导。
 *
 * <p>流程（一步一步问）：
 * <pre>
 *   #广播 添加
 *     → 选循环类型：1 一次性 / 2 每天 / 3 每周 / 4 按间隔 / 9 取消
 *     → 按类型问时间：
 *          1 → 2027-01-01 00:00
 *          2 → 20:00
 *          3 → 星期（sat,sun 或 6,7），再问 20:00
 *          4 → 间隔秒数（如 1800）
 *     → 问播报内容
 *     → 完成
 * </pre>
 *
 * <p><b>关键</b>：处于向导中时，该用户在该群发的**任何文本都不会转发进游戏**，
 * 而是被当作向导输入（见 {@code inSession}）。超时 10 分钟自动放弃。
 */
public final class AnnounceWizard {

    private static final KeleFileLog LOGGER = KeleFileLog.get("AnnounceWizard");

    /** 会话超时（毫秒）：太久没输入就放弃，避免长期吞掉正常聊天。 */
    private static final long TIMEOUT_MS = 10 * 60 * 1000L;

    /** 步骤。 */
    private static final int STEP_TYPE = 1;
    private static final int STEP_TIME = 2;
    private static final int STEP_WEEKDAY = 3;
    private static final int STEP_MONTHDAY = 6;
    private static final int STEP_INTERVAL = 4;
    private static final int STEP_CONTENT = 5;

    private final Announcer announcer;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();

    public AnnounceWizard(Announcer announcer) {
        this.announcer = announcer;
    }

    /** 单次向导的临时状态。 */
    private static final class Draft {
        int step = STEP_TYPE;
        int type;                       // 1 一次性 2 每天 3 每周 4 按间隔
        LocalDateTime at;
        LocalTime time;
        Set<Integer> weekdays = new HashSet<>();
        long interval = 600;
        int monthDay;
        String message = "";
        long updatedAt = System.currentTimeMillis();
    }

    private static String key(String groupId, String userId) {
        return groupId + ":" + userId;
    }

    /**
     * 是否处于向导中（该用户的文本应被截获、不转发）。
     */
    public boolean inSession(String groupId, String userId) {
        Draft d = drafts.get(key(groupId, userId));
        if (d == null) {
            return false;
        }
        if (System.currentTimeMillis() - d.updatedAt > TIMEOUT_MS) {
            drafts.remove(key(groupId, userId));
            return false;
        }
        return true;
    }

    /** 开始向导，返回第一问。 */
    public String begin(String groupId, String userId) {
        Draft d = new Draft();
        drafts.put(key(groupId, userId), d);
        LOGGER.info("[向导] 群 {} 用户 {} 开始添加定时广播", groupId, userId);
        return firstQuestion();
    }

    /** 取消向导。 */
    public String cancel(String groupId, String userId) {
        Draft removed = drafts.remove(key(groupId, userId));
        return removed == null ? Lang.t("k.564fc95fd7") : Lang.t("k.5921ffccad");
    }

    private static String firstQuestion() {
        return Lang.t("k.34071ce0bb")
                + Lang.t("k.a2b6f04809")
                + Lang.t("k.55d8496848")
                + Lang.t("k.b68dd49654")
                + Lang.t("k.b88bd18bfc")
                + Lang.t("k.a6142a5300")
                + Lang.t("k.59dd196f2f");
    }

    /**
     * 处理一次输入。
     *
     * @return 下一步提示；返回 {@code null} 表示不在向导中（交回正常流程）
     */
    public String input(String groupId, String userId, String text) {
        String k = key(groupId, userId);
        Draft d = drafts.get(k);
        if (d == null) {
            return null;
        }
        if (System.currentTimeMillis() - d.updatedAt > TIMEOUT_MS) {
            drafts.remove(k);
            return null;
        }
        d.updatedAt = System.currentTimeMillis();
        String s = text == null ? "" : text.trim();
        if (s.equals("9") || s.equalsIgnoreCase(Lang.t("k.cbf42093a8"))
                || s.equalsIgnoreCase("cancel") || s.equals("退出")) {
            drafts.remove(k);
            return Lang.t("k.5921ffccad");
        }
        try {
            switch (d.step) {
                case STEP_TYPE:
                    return handleType(d, k, s);
                case STEP_TIME:
                    return handleTime(d, k, s);
                case STEP_WEEKDAY:
                    return handleWeekday(d, k, s);
                case STEP_MONTHDAY:
                    return handleMonthDay(d, k, s);
                case STEP_INTERVAL:
                    return handleInterval(d, k, s);
                case STEP_CONTENT:
                    return handleContent(d, k, s);
                default:
                    drafts.remove(k);
                    return Lang.t("k.2ac1595635");
            }
        } catch (Exception e) {
            LOGGER.warn("[向导] 处理输入失败：{}", e.toString());
            drafts.remove(k);
            return Lang.t("k.161a39f428");
        }
    }

    private String handleType(Draft d, String k, String s) {
        int type;
        switch (s) {
            case "1": type = 1; break;
            case "2": type = 2; break;
            case "3": type = 3; break;
            case "4": type = 4; break;
            case "5": type = 5; break;
            default:
                return Lang.t("k.2412c0bab1") + firstQuestion();
        }
        d.type = type;
        switch (type) {
            case 1:
                d.step = STEP_TIME;
                return Lang.t("k.06d34e07f3")
                        + Lang.t("k.5e35317fcc")
                        + Lang.t("k.1e1a19d58d");
            case 2:
                d.step = STEP_TIME;
                return Lang.t("k.37c3809a9b");
            case 3:
                d.step = STEP_WEEKDAY;
                return Lang.t("k.8be45ded68");
            case 4:
                d.step = STEP_MONTHDAY;
                return Lang.t("k.1f127465d4");
            default:
                d.step = STEP_INTERVAL;
                return Lang.t("k.41cefe68af");
        }
    }

    private String handleTime(Draft d, String k, String s) {
        if (d.type == 1) {
            LocalDateTime at = Announcer.parseDateTime(s);
            if (at == null) {
                return Lang.t("k.e602c5563b");
            }
            if (at.isBefore(java.time.LocalDateTime.now())) {
                // 用户很容易只写「03:55」被解析成今天凌晨（已过），
                // 之前静默标成「已发」→ 他以为添加成功了却什么都不发。
                return Lang.t("k.bc1ace4745")
                        + java.time.LocalDateTime.now().toString().replace('T', ' ').substring(0, 16)
                        + Lang.t("k.db77e43346");
            }
            d.at = at;
        } else {
            LocalTime t = Announcer.parseTime(s);
            if (t == null) {
                return Lang.t("k.f6e5c9347c");
            }
            d.time = t;
        }
        d.step = STEP_CONTENT;
        return askContent();
    }

    private String handleWeekday(Draft d, String k, String s) {
        Set<Integer> wd = Announcer.parseWeekdays(s);
        if (wd.isEmpty()) {
            return Lang.t("k.7cb813c610");
        }
        d.weekdays = wd;
        d.step = STEP_TIME;
        return Lang.t("k.3c267e6407");
    }

    private String handleMonthDay(Draft d, String k, String s) {
        int day;
        try {
            day = Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return Lang.t("k.45001b6703");
        }
        if (day < 1 || day > 31) {
            return Lang.t("k.8a4b5cae65");
        }
        d.monthDay = day;
        d.step = STEP_TIME;
        return Lang.t("k.3c267e6407");
    }

    private String handleInterval(Draft d, String k, String s) {
        long sec;
        try {
            sec = Long.parseLong(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return Lang.t("k.8fe7d9dc41");
        }
        if (sec < 10) {
            return Lang.t("k.297c6239a4");
        }
        d.interval = sec;
        d.step = STEP_CONTENT;
        return askContent();
    }

    private static String askContent() {
        return Lang.t("k.e9dc11bc73");
    }

    private String handleContent(Draft d, String k, String s) {
        if (s.isEmpty()) {
            return Lang.t("k.c89a5b90c1");
        }
        if (s.length() > 500) {
            return Lang.t("k.158aeeed2d");
        }
        d.message = s;
        drafts.remove(k);

        LocalTime from = null;
        LocalTime to = null;
        long interval = d.interval;
        if (d.type == 2 || d.type == 3 || d.type == 4) {
            // 每天/每周/每月：把指定时间当成「只在那一刻附近播」——用时间窗口
            // 表达（该分钟内触发一次），间隔取对应周期兜底。
            from = d.time;
            to = d.time.plusMinutes(1);
            if (d.type == 2) {
                interval = 24 * 3600L;
            } else if (d.type == 3) {
                interval = 7 * 24 * 3600L;
            } else {
                interval = 31L * 24 * 3600L;
            }
        }
        int index = announcer.addDynamic(d.message, interval, d.at,
                d.weekdays, d.type == 4 ? d.monthDay : 0, from, to);
        StringBuilder sb = new StringBuilder(Lang.t("k.e4cf25d453")).append(index).append(Lang.t("k.2b13f4f675"));
        sb.append(Lang.t("k.dba4ed7cb6"));
        if (d.at != null) {
            sb.append(Lang.t("k.49b9cce263")).append(d.at.toString().replace('T', ' '));
        } else if (d.type == 2) {
            sb.append(Lang.t("k.273fdca04c")).append(d.time);
        } else if (d.type == 3) {
            sb.append(Lang.t("k.d59ff61022")).append(d.weekdays.toString().replaceAll("[\\[\\]]", ""))
                    .append(Lang.t("k.3d460f8ffa")).append(d.time);
        } else if (d.type == 4) {
            sb.append(Lang.t("k.1b1ad26d99")).append(d.monthDay).append(Lang.t("k.cd894db206")).append(d.time);
        } else {
            sb.append(Lang.t("k.7a7497e6bf")).append(interval).append(Lang.t("k.ab02a5a162"));
        }
        sb.append(Lang.t("k.ed1c76f073")).append(d.message);
        sb.append(Lang.t("k.5f6080383c"));
        return sb.toString();
    }
}
