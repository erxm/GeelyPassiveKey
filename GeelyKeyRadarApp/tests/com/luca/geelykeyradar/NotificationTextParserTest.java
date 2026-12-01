package com.luca.geelykeyradar;

/** 官方钥匙通知栏文案与按钮解析回归（覆盖 SNC 中文通知及几何 DigtalKeyService 英文通知）。 */
public final class NotificationTextParserTest {
    public static void main(String[] args) {
        buttonClassificationCoversAllBrands();
        connectionHintsHandleChineseAndEnglish();
        parkAndLockHintsStayAccurate();
        System.out.println("NotificationTextParserTest passed");
    }

    private static void buttonClassificationCoversAllBrands() {
        check(NotificationTextParser.classifyButtonText("解锁")
                == NotificationTextParser.ButtonRole.UNLOCK, "中文解锁按钮");
        check(NotificationTextParser.classifyButtonText("上锁")
                == NotificationTextParser.ButtonRole.LOCK, "中文上锁按钮");
        check(NotificationTextParser.classifyButtonText("闭锁")
                == NotificationTextParser.ButtonRole.LOCK, "领克闭锁按钮");
        check(NotificationTextParser.classifyButtonText("UnLock")
                == NotificationTextParser.ButtonRole.UNLOCK, "几何英文 UnLock 按钮");
        check(NotificationTextParser.classifyButtonText("Lock")
                == NotificationTextParser.ButtonRole.LOCK, "几何英文 Lock 按钮");
        check(NotificationTextParser.classifyButtonText("[ Digtal Key ]")
                == NotificationTextParser.ButtonRole.NONE, "标题不得误判为控制按钮");
    }

    private static void connectionHintsHandleChineseAndEnglish() {
        check(Boolean.TRUE.equals(NotificationTextParser.parseConnectionHint("数字钥匙已连接")),
                "领克/银河已连接文案");
        check(Boolean.TRUE.equals(NotificationTextParser.parseConnectionHint("手机钥匙已连接")),
                "领克字符串已连接文案");
        check(Boolean.TRUE.equals(NotificationTextParser.parseConnectionHint("Digtal Key : Connected")),
                "英文 Connected 文案");
        check(Boolean.FALSE.equals(NotificationTextParser.parseConnectionHint("数字钥匙未连接")),
                "未连接文案");
        check(Boolean.FALSE.equals(NotificationTextParser.parseConnectionHint("车辆未连接")),
                "几何车辆未连接文案");
        check(Boolean.FALSE.equals(NotificationTextParser.parseConnectionHint(" Digtal Key : UnConnected")),
                "几何 UnConnected 必须先于 connected 判定为未连接");
        check(Boolean.FALSE.equals(NotificationTextParser.parseConnectionHint("Digtal Key : Disconnected")),
                "英文 Disconnected 必须判定为未连接");
        check(Boolean.FALSE.equals(NotificationTextParser.parseConnectionHint("手机蓝牙已关闭，无法连接车辆")),
                "蓝牙关闭提示判定为未连接");
        check(NotificationTextParser.parseConnectionHint("[ Digtal Key ]") == null,
                "无连接态词的标题保持未知");
    }

    private static void parkAndLockHintsStayAccurate() {
        check("行驶中".equals(NotificationTextParser.parseParkStatus("当前车辆行驶中")), "行驶状态");
        check("LOCKED".equals(NotificationTextParser.parseLockHint("车辆已闭锁")), "闭锁态");
        check("UNLOCKED".equals(NotificationTextParser.parseLockHint("车辆已解锁")), "解锁态");
        check(NotificationTextParser.parseLockHint("数字钥匙已连接") == null, "连接状态不冒充锁态");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
