# -*- coding: utf-8 -*-
"""Announcer：加每月条件 + 一次性发完自动删除。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
P = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\system\Announcer.java"

t = io.open(P, encoding="utf-8").read()
o = t


def rep(old, new, why):
    global t
    if old not in t:
        print("  !! MISS:", why)
        return
    t = t.replace(old, new, 1)
    print("  ok:", why)


# 1) Item 加 monthDay
rep('''        /** true = 来自 config.yml；false = 群内命令添加（存 json）。 */
        boolean fromConfig = true;''',
    '''        /** true = 来自 config.yml；false = 群内命令添加（存 json）。 */
        boolean fromConfig = true;
        /** 每月几号（1-31）；0 = 不按月。 */
        int monthDay;''', "monthDay field")

# 2) matchesSchedule 加月日
rep('''    static boolean matchesSchedule(Item it, java.time.ZonedDateTime now) {
        if (!it.weekdays.isEmpty()
                && !it.weekdays.contains(now.getDayOfWeek().getValue())) {
            return false;
        }''',
    '''    static boolean matchesSchedule(Item it, java.time.ZonedDateTime now) {
        // 每月几号（31 号在 2 月不存在 → 该月跳过，符合直觉）
        if (it.monthDay > 0 && now.getDayOfMonth() != it.monthDay) {
            return false;
        }
        if (!it.weekdays.isEmpty()
                && !it.weekdays.contains(now.getDayOfWeek().getValue())) {
            return false;
        }''', "monthDay match")

# 3) addDynamic 加 monthDay 参数
rep('''    public int addDynamic(String message, long interval, java.time.LocalDateTime at,
                          java.util.Set<Integer> weekdays,
                          java.time.LocalTime timeFrom, java.time.LocalTime timeTo) {''',
    '''    public int addDynamic(String message, long interval, java.time.LocalDateTime at,
                          java.util.Set<Integer> weekdays, int monthDay,
                          java.time.LocalTime timeFrom, java.time.LocalTime timeTo) {''',
    "addDynamic signature")

rep('''        it.weekdays = weekdays == null ? new java.util.HashSet<>() : weekdays;''',
    '''        it.weekdays = weekdays == null ? new java.util.HashSet<>() : weekdays;
        it.monthDay = monthDay;''', "addDynamic monthDay")

# 4) save：写 month_day
rep('''                o.addProperty("sent", it.sent);''',
    '''                if (it.monthDay > 0) {
                    o.addProperty("month_day", it.monthDay);
                }
                o.addProperty("sent", it.sent);''', "save monthDay")

# 5) load：读 month_day
rep('''                    if (o.has("sent") && o.get("sent").getAsBoolean()) {
                        it.sent = true;
                    }''',
    '''                    if (o.has("month_day")) {
                        it.monthDay = o.get("month_day").getAsInt();
                    }
                    if (o.has("sent") && o.get("sent").getAsBoolean()) {
                        it.sent = true;
                    }''', "load monthDay")

# 6) condDesc 显示每月
rep('''        StringBuilder sb = new StringBuilder();
        if (it.weekdays.isEmpty()) {
            sb.append("每 ").append(it.intervalSeconds).append(" 秒");
        } else {''',
    '''        StringBuilder sb = new StringBuilder();
        if (it.monthDay > 0) {
            sb.append("每月 ").append(it.monthDay).append(" 号");
            if (it.timeFrom != null && it.timeTo != null) {
                sb.append(' ').append(it.timeFrom);
            }
            return sb.toString();
        }
        if (it.weekdays.isEmpty()) {
            sb.append("每 ").append(it.intervalSeconds).append(" 秒");
        } else {''', "condDesc monthDay")

# 7) 一次性发完自动删除（动态项）
rep('''        for (Item it : due) {
            String text = it.message''',
    '''        for (Item it : due) {
            String text = it.message''', "noop")
# 真正的删除加在发送循环末尾：找到 send 循环结束位置
idx = t.find('''            for (String groupId : targetGroups("system.announce.groups")) {''')
assert idx > 0, "send loop anchor"

if t != o:
    io.open(P, "w", encoding="utf-8", newline="\n").write(t)
    print("written part1")
else:
    print("NO CHANGE")
