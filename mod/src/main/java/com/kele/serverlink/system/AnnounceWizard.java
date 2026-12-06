package com.kele.serverlink.system;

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
        return removed == null ? "当前没有进行中的添加流程。" : "已取消添加。";
    }

    private static String firstQuestion() {
        return "添加定时广播 —— 请选择循环类型（回复数字）：\n"
                + "1. 一次性（指定日期时间，只发一次）\n"
                + "2. 每天（每天指定时间）\n"
                + "3. 每周（指定星期 + 时间）\n"
                + "4. 每月（指定几号 + 时间）\n"
                + "5. 按间隔（每隔 N 秒）\n"
                + "9. 取消";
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
        if (s.equals("9") || s.equalsIgnoreCase("取消")
                || s.equalsIgnoreCase("cancel") || s.equals("退出")) {
            drafts.remove(k);
            return "已取消添加。";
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
                    return "状态异常，已重置。请重新发 #广播 添加。";
            }
        } catch (Exception e) {
            LOGGER.warn("[向导] 处理输入失败：{}", e.toString());
            drafts.remove(k);
            return "输入有误，已退出添加流程。请重新发 #广播 添加。";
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
                return "请回复 1-5（或 9 取消）：\n" + firstQuestion();
        }
        d.type = type;
        switch (type) {
            case 1:
                d.step = STEP_TIME;
                return "请输入**执行时刻**（完整年月日时分）\n"
                        + "格式：年-月-日 时:分，例如 2027-01-01 20:00\n"
                        + "只写年月日（如 2027-01-01）则默认 00:00";
            case 2:
                d.step = STEP_TIME;
                return "请输入**每天的播报时间**，格式 20:00：";
            case 3:
                d.step = STEP_WEEKDAY;
                return "请输入**星期**（可多个），例如 sat,sun 或 周六,周日 或 6,7：";
            case 4:
                d.step = STEP_MONTHDAY;
                return "请输入**每月几号**（1-31，如 15）：";
            default:
                d.step = STEP_INTERVAL;
                return "请输入**间隔秒数**，例如 1800（30 分钟）：";
        }
    }

    private String handleTime(Draft d, String k, String s) {
        if (d.type == 1) {
            LocalDateTime at = Announcer.parseDateTime(s);
            if (at == null) {
                return "格式不对，请按 年-月-日 时:分 回复，例如 2027-01-01 20:00（或 9 取消）：";
            }
            if (at.isBefore(java.time.LocalDateTime.now())) {
                // 用户很容易只写「03:55」被解析成今天凌晨（已过），
                // 之前静默标成「已发」→ 他以为添加成功了却什么都不发。
                return "这个时间已经过去了（现在是 "
                        + java.time.LocalDateTime.now().toString().replace('T', ' ').substring(0, 16)
                        + "）\n请重新输入完整时刻，或写成明天/后天的日期：";
            }
            d.at = at;
        } else {
            LocalTime t = Announcer.parseTime(s);
            if (t == null) {
                return "时间格式不对，请按 20:00 回复（或 9 取消）：";
            }
            d.time = t;
        }
        d.step = STEP_CONTENT;
        return askContent();
    }

    private String handleWeekday(Draft d, String k, String s) {
        Set<Integer> wd = Announcer.parseWeekdays(s);
        if (wd.isEmpty()) {
            return "没认出星期，请用 sat,sun / 周六,周日 / 6,7 这种写法（或 9 取消）：";
        }
        d.weekdays = wd;
        d.step = STEP_TIME;
        return "请输入**播报时间**，格式 20:00：";
    }

    private String handleMonthDay(Draft d, String k, String s) {
        int day;
        try {
            day = Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return "请输入 1-31 的数字（或 9 取消）：";
        }
        if (day < 1 || day > 31) {
            return "每月几号要在 1-31 之间，请重新输入（或 9 取消）：";
        }
        d.monthDay = day;
        d.step = STEP_TIME;
        return "请输入**播报时间**，格式 20:00：";
    }

    private String handleInterval(Draft d, String k, String s) {
        long sec;
        try {
            sec = Long.parseLong(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return "请输入数字秒数，例如 1800（或 9 取消）：";
        }
        if (sec < 10) {
            return "间隔至少 10 秒，请重新输入（或 9 取消）：";
        }
        d.interval = sec;
        d.step = STEP_CONTENT;
        return askContent();
    }

    private static String askContent() {
        return "请输入**播报内容**（支持 {online} / {max} 占位符）：";
    }

    private String handleContent(Draft d, String k, String s) {
        if (s.isEmpty()) {
            return "内容不能为空，请重新输入（或 9 取消）：";
        }
        if (s.length() > 500) {
            return "内容太长（最多 500 字），请精简后重新发送（或 9 取消）：";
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
        StringBuilder sb = new StringBuilder("已添加定时广播（第 ").append(index).append(" 条）：\n");
        sb.append("条件：");
        if (d.at != null) {
            sb.append("一次性 ").append(d.at.toString().replace('T', ' '));
        } else if (d.type == 2) {
            sb.append("每天 ").append(d.time);
        } else if (d.type == 3) {
            sb.append("每周 ").append(d.weekdays.toString().replaceAll("[\\[\\]]", ""))
                    .append(" 的 ").append(d.time);
        } else if (d.type == 4) {
            sb.append("每月 ").append(d.monthDay).append(" 号 ").append(d.time);
        } else {
            sb.append("每 ").append(interval).append(" 秒");
        }
        sb.append("\n内容：").append(d.message);
        sb.append("\n发 #广播 列表 查看全部。");
        return sb.toString();
    }
}
