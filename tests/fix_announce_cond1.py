# -*- coding: utf-8 -*-
"""定时广播：加条件（星期 / 时间段 / 一次性）。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"

t = io.open(P, encoding="utf-8").read()
o = t

# ---------- 1) Item 扩展字段 ----------
old_item = '''        private Item(String message, long intervalSeconds, long nextDueAt) {
            this.message = message;
            this.intervalSeconds = intervalSeconds;
            this.nextDueAt = nextDueAt;
        }'''
new_item = '''        /** 只在这些星期发（1=周一 … 7=周日）；空 = 每天。 */
        private java.util.Set<Integer> weekdays = new java.util.HashSet<>();
        /** 每天只在这个时间段内发（含 from，不含 to）；null = 全天。 */
        private java.time.LocalTime timeFrom;
        private java.time.LocalTime timeTo;
        /** 一次性播报的时刻；非 null 时忽略 interval，到点发一次。 */
        private java.time.LocalDateTime at;
        /** 一次性是否已发过。 */
        private boolean sent;

        private Item(String message, long intervalSeconds, long nextDueAt) {
            this.message = message;
            this.intervalSeconds = intervalSeconds;
            this.nextDueAt = nextDueAt;
        }
    }

    /** 解析星期列表：支持 sat/sun、周六/周日、6/7。 */
    private static java.util.Set<Integer> parseWeekdays(Object raw) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        if (raw == null) {
            return out;
        }
        java.util.List<?> list;
        if (raw instanceof List) {
            list = (List<?>) raw;
        } else {
            list = java.util.Arrays.asList(String.valueOf(raw).split("[,;\\\\s]+"));
        }
        for (Object o : list) {
            String s = String.valueOf(o).trim().toLowerCase();
            if (s.isEmpty()) {
                continue;
            }
            int d = weekdayOf(s);
            if (d > 0) {
                out.add(d);
            }
        }
        return out;
    }

    /** 单个星期标识 → 1..7；认不出返回 -1。 */
    private static int weekdayOf(String s) {
        switch (s) {
            case "mon": case "monday": case "周一": case "星期一": case "1":
                return 1;
            case "tue": case "tuesday": case "周二": case "星期二": case "2":
                return 2;
            case "wed": case "wednesday": case "周三": case "星期三": case "3":
                return 3;
            case "thu": case "thursday": case "周四": case "星期四": case "4":
                return 4;
            case "fri": case "friday": case "周五": case "星期五": case "5":
                return 5;
            case "sat": case "saturday": case "周六": case "星期六": case "6":
                return 6;
            case "sun": case "sunday": case "周日": case "星期日": case "星期天": case "7":
                return 7;
            default:
                return -1;
        }
    }

    /** 解析 "20:00" 这类时间；失败返回 null。 */
    private static java.time.LocalTime parseTime(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim();
        try {
            if (s.contains(":")) {
                String[] p = s.split(":");
                return java.time.LocalTime.of(
                        Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()));
            }
            return java.time.LocalTime.of(Integer.parseInt(s), 0);
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析 "2027-01-01 00:00" 或 "2027-01-01T00:00"；失败返回 null。 */
    private static java.time.LocalDateTime parseDateTime(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim().replace('T', ' ');
        try {
            if (s.length() <= 10) {
                return java.time.LocalDate.parse(s).atStartOfDay();
            }
            return java.time.LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (Exception e) {
            return null;
        }
    }

    /** 当前时间是否满足该条目的星期/时间段约束。 */
    private static boolean matchesSchedule(Item it, java.time.ZonedDateTime now) {
        if (!it.weekdays.isEmpty()
                && !it.weekdays.contains(now.getDayOfWeek().getValue())) {
            return false;
        }
        if (it.timeFrom == null || it.timeTo == null) {
            return true;
        }
        java.time.LocalTime t = now.toLocalTime();
        if (it.timeFrom.isBefore(it.timeTo)) {
            // 普通区间，如 20:00–22:00
            return !t.isBefore(it.timeFrom) && t.isBefore(it.timeTo);
        }
        // 跨午夜，如 22:00–02:00
        return !t.isBefore(it.timeFrom) || t.isBefore(it.timeTo);'''
if old_item in t:
    t = t.replace(old_item, new_item, 1)
    print("  ok: item fields + parsers")
else:
    print("  !! MISS: item anchor")

io.open(P, "w", encoding="utf-8", newline="\n").write(t)
print("written part1")
