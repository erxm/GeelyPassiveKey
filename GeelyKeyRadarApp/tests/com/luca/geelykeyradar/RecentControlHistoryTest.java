package com.luca.geelykeyradar;

import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/** 首页最近三次解闭锁的时间顺序、持久化往返和显示格式回归。 */
public final class RecentControlHistoryTest {
    public static void main(String[] args) {
        keepsOnlyNewestThreeInDisplayOrder();
        persistsStrictlyAndIgnoresCorruptRows();
        formatsExactTimesAndTriggerLabels();
        System.out.println("RecentControlHistoryTest passed");
    }

    private static void keepsOnlyNewestThreeInDisplayOrder() {
        RecentControlHistory history = new RecentControlHistory();
        history.record(RecentControlHistory.Action.UNLOCK, RecentControlHistory.Trigger.AUTO,
                timestamp(2026, Calendar.DECEMBER, 3, 18, 1, 2));
        history.record(RecentControlHistory.Action.LOCK, RecentControlHistory.Trigger.AUTO,
                timestamp(2026, Calendar.DECEMBER, 3, 18, 2, 3));
        history.record(RecentControlHistory.Action.UNLOCK, RecentControlHistory.Trigger.MANUAL,
                timestamp(2026, Calendar.DECEMBER, 3, 18, 3, 4));
        history.record(RecentControlHistory.Action.LOCK, RecentControlHistory.Trigger.MANUAL,
                timestamp(2026, Calendar.DECEMBER, 3, 18, 4, 5));

        List<RecentControlHistory.Entry> entries = history.snapshot();
        check(entries.size() == RecentControlHistory.MAX_ENTRIES, "首页只能保留最近三条记录");
        check(entries.get(0).action == RecentControlHistory.Action.LOCK
                        && entries.get(0).trigger == RecentControlHistory.Trigger.MANUAL,
                "最新动作必须排在第一行");
        check(entries.get(2).occurredAtMs
                        == timestamp(2026, Calendar.DECEMBER, 3, 18, 2, 3),
                "第四条写入后必须淘汰最旧一条");
    }

    private static void persistsStrictlyAndIgnoresCorruptRows() {
        RecentControlHistory original = new RecentControlHistory();
        original.record(RecentControlHistory.Action.UNLOCK, RecentControlHistory.Trigger.AUTO,
                timestamp(2026, Calendar.DECEMBER, 3, 19, 42, 15));
        original.record(RecentControlHistory.Action.LOCK, RecentControlHistory.Trigger.MANUAL,
                timestamp(2026, Calendar.DECEMBER, 3, 19, 45, 10));

        RecentControlHistory restored = RecentControlHistory.decode(original.encode());
        List<RecentControlHistory.Entry> entries = restored.snapshot();
        check(entries.size() == 2, "合法记录必须完整往返");
        check(entries.get(0).action == RecentControlHistory.Action.LOCK
                        && entries.get(0).trigger == RecentControlHistory.Trigger.MANUAL
                        && entries.get(0).occurredAtMs
                        == timestamp(2026, Calendar.DECEMBER, 3, 19, 45, 10),
                "持久化后动作、触发方式和时间必须保持不变");

        RecentControlHistory corrupted = RecentControlHistory.decode(
                "UNKNOWN,AUTO,1\nUNLOCK,BOGUS,2\nLOCK,AUTO,-1\n"
                        + "LOCK,MANUAL," + timestamp(2026, Calendar.DECEMBER, 3, 20, 0, 0));
        check(corrupted.snapshot().size() == 1
                        && corrupted.snapshot().get(0).action == RecentControlHistory.Action.LOCK,
                "损坏行必须被忽略，合法行仍可显示");
    }

    private static void formatsExactTimesAndTriggerLabels() {
        RecentControlHistory history = new RecentControlHistory();
        history.record(RecentControlHistory.Action.UNLOCK, RecentControlHistory.Trigger.AUTO,
                timestamp(2026, Calendar.DECEMBER, 3, 19, 42, 15));
        history.record(RecentControlHistory.Action.LOCK, RecentControlHistory.Trigger.MANUAL,
                timestamp(2025, Calendar.DECEMBER, 31, 23, 59, 58));
        String text = RecentControlHistory.formatForDisplay(history.snapshot(),
                timestamp(2026, Calendar.DECEMBER, 3, 21, 0, 0),
                TimeZone.getTimeZone("Asia/Shanghai"));
        check(text.contains("解锁 · 12-03 19:42:15 · 自动"), "当年记录应显示月日时分秒和自动标签");
        check(text.contains("上锁 · 2025-12-31 23:59:58 · 手动"), "跨年记录必须带年份和手动标签");
        check(text.indexOf("解锁") < text.indexOf("上锁"), "界面必须最新在前");
    }

    private static long timestamp(int year, int month, int day, int hour, int minute, int second) {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        calendar.clear();
        calendar.set(year, month, day, hour, minute, second);
        return calendar.getTimeInMillis();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
