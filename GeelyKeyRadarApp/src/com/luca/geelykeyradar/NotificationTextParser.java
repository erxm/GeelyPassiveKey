package com.luca.geelykeyradar;

import java.util.Locale;

/**
 * 官方钥匙通知栏文案解析（纯 Java）：
 * 同时兼容 SNC 新代（吉利汽车 / 银河 / 领克：中文“解锁 / 上锁 / 闭锁 / 已连接 / 未连接”）
 * 与旧代 DigtalKeyService（吉利几何：layout_notification_bar 的 “UnLock / Lock / UnConnected / Connected”）。
 */
final class NotificationTextParser {
    enum ButtonRole {
        NONE,
        UNLOCK,
        LOCK
    }

    private NotificationTextParser() {
    }

    static ButtonRole classifyButtonText(String raw) {
        if (raw == null) return ButtonRole.NONE;
        String text = raw.trim();
        if (text.isEmpty()) return ButtonRole.NONE;
        String lower = text.toLowerCase(Locale.ROOT);
        if ("解锁".equals(text) || "unlock".equals(lower)) {
            return ButtonRole.UNLOCK;
        }
        if ("上锁".equals(text) || "闭锁".equals(text) || "lock".equals(lower)) {
            return ButtonRole.LOCK;
        }
        return ButtonRole.NONE;
    }

    static Boolean parseConnectionHint(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        if (text.contains("未连接") || text.contains("已断开") || text.contains("蓝牙已关闭")
                || lower.contains("unconnected") || lower.contains("disconnected")) {
            return Boolean.FALSE;
        }
        if (text.contains("已连接") || lower.contains("connected")) {
            return Boolean.TRUE;
        }
        return null;
    }

    static String parseParkStatus(String text) {
        if (text == null || text.isEmpty()) return null;
        if (text.contains("行驶中")) return "行驶中";
        if (text.contains("充电中")) return "充电中";
        if (text.contains("放电中")) return "放电中";
        if (text.contains("已插枪")) return "已插枪";
        if (text.contains("已驻车")) return "已驻车";
        return null;
    }

    static String parseLockHint(String text) {
        if (text == null || text.isEmpty()) return null;
        if (text.contains("已上锁") || text.contains("已闭锁") || text.contains("已锁车")) {
            return "LOCKED";
        }
        if (text.contains("已解锁") || text.contains("未上锁") || text.contains("未闭锁")) {
            return "UNLOCKED";
        }
        return null;
    }
}
