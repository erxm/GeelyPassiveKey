package com.luca.geelykeyradar;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** 首页最近三次解闭锁指令的有界纯 Java 模型，持久化格式与界面格式共用同一份实现。 */
final class RecentControlHistory {
    static final int MAX_ENTRIES = 3;
    private static final String LINE_SEPARATOR = "\n";
    private static final String FIELD_SEPARATOR = ",";

    enum Action {
        UNLOCK("解锁"),
        LOCK("上锁");

        final String displayLabel;

        Action(String displayLabel) {
            this.displayLabel = displayLabel;
        }
    }

    enum Trigger {
        AUTO("自动"),
        MANUAL("手动");

        final String displayLabel;

        Trigger(String displayLabel) {
            this.displayLabel = displayLabel;
        }
    }

    static final class Entry {
        final Action action;
        final Trigger trigger;
        final long occurredAtMs;

        Entry(Action action, Trigger trigger, long occurredAtMs) {
            this.action = action;
            this.trigger = trigger;
            this.occurredAtMs = occurredAtMs;
        }
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();

    /** 最新记录始终在第一条，超过三条立即淘汰最旧记录。 */
    synchronized void record(Action action, Trigger trigger, long occurredAtMs) {
        if (action == null || trigger == null || occurredAtMs <= 0L) return;
        entries.addFirst(new Entry(action, trigger, occurredAtMs));
        List<Entry> ordered = new ArrayList<>(entries);
        ordered.sort((left, right) -> Long.compare(right.occurredAtMs, left.occurredAtMs));
        entries.clear();
        entries.addAll(ordered);
        while (entries.size() > MAX_ENTRIES) entries.removeLast();
    }

    /** 返回从新到旧的只读快照，界面无法意外修改持久化状态。 */
    synchronized List<Entry> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    /** 使用固定三字段格式保存，升级时可忽略损坏行而不是清空全部历史。 */
    synchronized String encode() {
        StringBuilder encoded = new StringBuilder();
        for (Entry entry : entries) {
            if (encoded.length() > 0) encoded.append(LINE_SEPARATOR);
            encoded.append(entry.action.name()).append(FIELD_SEPARATOR)
                    .append(entry.trigger.name()).append(FIELD_SEPARATOR)
                    .append(entry.occurredAtMs);
        }
        return encoded.toString();
    }

    /** 解码时严格验证枚举和时间，损坏或未来版本字段不会影响其余有效记录。 */
    static RecentControlHistory decode(String encoded) {
        RecentControlHistory history = new RecentControlHistory();
        if (encoded == null || encoded.trim().isEmpty()) return history;
        String[] lines = encoded.split("\\n");
        for (int index = 0; index < lines.length && history.size() < MAX_ENTRIES; index++) {
            String[] fields = lines[index].trim().split(",", -1);
            if (fields.length != 3) continue;
            try {
                Action action = Action.valueOf(fields[0]);
                Trigger trigger = Trigger.valueOf(fields[1]);
                long occurredAtMs = Long.parseLong(fields[2]);
                if (occurredAtMs > 0L) history.appendDecoded(new Entry(action, trigger, occurredAtMs));
            } catch (IllegalArgumentException ignored) {
                // 单条异常记录不能抹掉其余可展示历史。
            }
        }
        return history;
    }

    /** 首页按“动作 · 时间 · 触发方式”显示，最新记录在最上方。 */
    static String formatForDisplay(List<Entry> entries, long referenceWallMs, TimeZone timeZone) {
        if (entries == null || entries.isEmpty()) return "暂无解闭锁记录";
        TimeZone safeZone = timeZone == null ? TimeZone.getDefault() : timeZone;
        StringBuilder text = new StringBuilder();
        for (Entry entry : entries) {
            if (entry == null) continue;
            if (text.length() > 0) text.append('\n');
            text.append(entry.action.displayLabel)
                    .append(" · ")
                    .append(formatTimestamp(entry.occurredAtMs, referenceWallMs, safeZone))
                    .append(" · ")
                    .append(entry.trigger.displayLabel);
        }
        return text.length() == 0 ? "暂无解闭锁记录" : text.toString();
    }

    private synchronized void appendDecoded(Entry entry) {
        if (entries.size() >= MAX_ENTRIES) return;
        entries.addLast(entry);
    }

    private synchronized int size() {
        return entries.size();
    }

    private static String formatTimestamp(long occurredAtMs, long referenceWallMs, TimeZone timeZone) {
        boolean sameYear = year(occurredAtMs, timeZone) == year(referenceWallMs, timeZone);
        String pattern = sameYear ? "MM-dd HH:mm:ss" : "yyyy-MM-dd HH:mm:ss";
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.ROOT);
        format.setTimeZone(timeZone);
        return format.format(new Date(occurredAtMs));
    }

    private static int year(long wallMs, TimeZone timeZone) {
        java.util.Calendar calendar = java.util.Calendar.getInstance(timeZone, Locale.ROOT);
        calendar.setTimeInMillis(wallMs);
        return calendar.get(java.util.Calendar.YEAR);
    }
}
