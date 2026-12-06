# -*- coding: utf-8 -*-
"""AnnounceWizard：加「每月」类型。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\AnnounceWizard.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) 步骤常量加 MONDHDAY
rep('''    private static final int STEP_WEEKDAY = 3;''',
    '''    private static final int STEP_WEEKDAY = 3;
    private static final int STEP_MONTHDAY = 6;''', "step const")

# 2) Draft 加 monthDay
rep('''        long interval = 600;
        String message = "";''',
    '''        long interval = 600;
        int monthDay;
        String message = "";''', "draft monthDay")

# 3) 选项加每月（按间隔改成 5）
rep('''                + "3. 每周（指定星期 + 时间）\\n"
                + "4. 按间隔（每隔 N 秒）\\n"
                + "9. 取消";''',
    '''                + "3. 每周（指定星期 + 时间）\\n"
                + "4. 每月（指定几号 + 时间）\\n"
                + "5. 按间隔（每隔 N 秒）\\n"
                + "9. 取消";''', "menu")

# 4) input 分发加 STEP_MONTHDAY
rep('''                case STEP_WEEKDAY:
                    return handleWeekday(d, k, s);''',
    '''                case STEP_WEEKDAY:
                    return handleWeekday(d, k, s);
                case STEP_MONTHDAY:
                    return handleMonthDay(d, k, s);''', "dispatch")

# 5) handleType：每月 → 问几号；按间隔改 5
rep('''        switch (s) {
            case "1": type = 1; break;
            case "2": type = 2; break;
            case "3": type = 3; break;
            case "4": type = 4; break;
            default:
                return "请回复 1-4（或 9 取消）：\\n" + firstQuestion();
        }''',
    '''        switch (s) {
            case "1": type = 1; break;
            case "2": type = 2; break;
            case "3": type = 3; break;
            case "4": type = 4; break;
            case "5": type = 5; break;
            default:
                return "请回复 1-5（或 9 取消）：\\n" + firstQuestion();
        }''', "type parse")

rep('''            case 3:
                d.step = STEP_WEEKDAY;
                return "请输入**星期**（可多个），例如 sat,sun 或 周六,周日 或 6,7：";
            default:
                d.step = STEP_INTERVAL;
                return "请输入**间隔秒数**，例如 1800（30 分钟）：";
        }''',
    '''            case 3:
                d.step = STEP_WEEKDAY;
                return "请输入**星期**（可多个），例如 sat,sun 或 周六,周日 或 6,7：";
            case 4:
                d.step = STEP_MONTHDAY;
                return "请输入**每月几号**（1-31，如 15）：";
            default:
                d.step = STEP_INTERVAL;
                return "请输入**间隔秒数**，例如 1800（30 分钟）：";
        }''', "type branch")

# 6) handleTime：type 1 用日期，其它（2/3/4）用 HH:mm
rep('''        if (d.type == 1) {''', '''        if (d.type == 1) {''', "noop")

# 7) 新增 handleMonthDay
rep('''    private String handleInterval(Draft d, String k, String s) {''',
    '''    private String handleMonthDay(Draft d, String k, String s) {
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

    private String handleInterval(Draft d, String k, String s) {''', "handleMonthDay")

# 8) handleContent：每月参数 + addDynamic 新签名
rep('''        LocalTime from = null;
        LocalTime to = null;
        long interval = d.interval;
        if (d.type == 2 || d.type == 3) {
            // 每天/每周：把指定时间当成「只在那一刻附近播」——用时间窗口
            // 表达：允许该分钟内触发一次，间隔取 24h/7d
            from = d.time;
            to = d.time.plusMinutes(1);
            interval = d.type == 2 ? 24 * 3600L : 7 * 24 * 3600L;
        }
        int index = announcer.addDynamic(d.message, interval, d.at,
                d.weekdays, from, to);''',
    '''        LocalTime from = null;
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
                d.weekdays, d.type == 4 ? d.monthDay : 0, from, to);''', "content addDynamic")

# 9) 完成回显加每月
rep('''        } else if (d.type == 3) {
            sb.append("每周 ").append(d.weekdays.toString().replaceAll("[\\\\[\\\\]]", ""))
                    .append(" 的 ").append(d.time);
        } else {''',
    '''        } else if (d.type == 3) {
            sb.append("每周 ").append(d.weekdays.toString().replaceAll("[\\\\[\\\\]]", ""))
                    .append(" 的 ").append(d.time);
        } else if (d.type == 4) {
            sb.append("每月 ").append(d.monthDay).append(" 号 ").append(d.time);
        } else {''', "done text")

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written")
else:
    print("NO CHANGE")
