package com.luca.geelykeyradar;

/** 首次连接引导状态机纯 Java 回归测试。 */
public final class FirstConnectFlowTest {
    public static void main(String[] args) {
        freshUserStartsAtStep1AndProgressesInOrder();
        upgradeUserWithLearnedCarIsNeverInterrupted();
        connectLearnSurfacesPreciseBlockers();
        permissionRevocationRollsBackStep();
        singleInstalledBrandIsSuggestedByDefault();
        System.out.println("FirstConnectFlowTest passed");
    }

    private static void freshUserStartsAtStep1AndProgressesInOrder() {
        check(FirstConnectFlow.shouldAutoLaunch(false, false, false),
                "全新用户首次启动应自动进入首次连接引导");
        check(!FirstConnectFlow.shouldAutoLaunch(false, true, false),
                "用户跳过后不得再次强弹引导");
        check(!FirstConnectFlow.shouldAutoLaunch(true, false, false),
                "已完成引导不得重复弹出");

        FirstConnectFlow.Input input = new FirstConnectFlow.Input();
        input.officialAppInstalled = true;
        FirstConnectFlow.State s1 = FirstConnectFlow.evaluate(input);
        check(s1.step == FirstConnectFlow.Step.SELECT_VEHICLE && s1.shouldShowResumeBanner,
                "无档案时应停留在第1步选择车型");

        input.hasGarageProfile = true;
        FirstConnectFlow.State s2 = FirstConnectFlow.evaluate(input);
        check(s2.step == FirstConnectFlow.Step.PERMISSIONS && s2.step1VehicleDone && !s2.step2PermissionsDone,
                "添加车辆后权限未齐应进入第2步");

        input.permissionsReady = true;
        FirstConnectFlow.State s3 = FirstConnectFlow.evaluate(input);
        check(s3.step == FirstConnectFlow.Step.CONNECT_LEARN
                        && s3.blocker == FirstConnectFlow.ConnectBlocker.SIGNAL_MISSING,
                "权限齐全后进入第3步连车学习，无车信号时提示走近车辆");

        input.signalFresh = true;
        s3 = FirstConnectFlow.evaluate(input);
        check(s3.step3SignalSeen && s3.blocker == FirstConnectFlow.ConnectBlocker.WAITING_OFFICIAL_CONNECT,
                "看到广播后提示等待官方 App 连接");

        input.hasLearnedAddress = true;
        input.officialConnected = true;
        FirstConnectFlow.State s4 = FirstConnectFlow.evaluate(input);
        check(s4.step == FirstConnectFlow.Step.COMPLETED && s4.step3AddressLearned && s4.canTestControl,
                "学到真实地址后进入第4步完成态且可试控");
    }

    private static void upgradeUserWithLearnedCarIsNeverInterrupted() {
        check(!FirstConnectFlow.shouldAutoLaunch(false, false, true),
                "已有已学车辆的老用户升级时绝对不能强制弹出引导");
        FirstConnectFlow.Input upgraded = new FirstConnectFlow.Input();
        upgraded.anyGarageLearnedAddress = true;
        upgraded.permissionsReady = true;
        FirstConnectFlow.State state = FirstConnectFlow.evaluate(upgraded);
        check(state.step == FirstConnectFlow.Step.COMPLETED && !state.shouldShowResumeBanner,
                "已有已学车辆时首页不应显示未完成引导横幅");
    }

    private static void connectLearnSurfacesPreciseBlockers() {
        FirstConnectFlow.Input input = new FirstConnectFlow.Input();
        input.hasGarageProfile = true;
        input.permissionsReady = true;

        input.officialAppInstalled = false;
        check(FirstConnectFlow.evaluate(input).blocker == FirstConnectFlow.ConnectBlocker.NO_OFFICIAL_APP,
                "未安装官方 App 时给出安装提醒");

        input.officialAppInstalled = true;
        input.systemCarConnectedNoNotification = true;
        check(FirstConnectFlow.evaluate(input).blocker
                        == FirstConnectFlow.ConnectBlocker.OFFICIAL_NO_NOTIFICATION,
                "蓝牙已连但缺官方通知时精准提示开官方通知与保活");

        input.systemCarConnectedNoNotification = false;
        input.officialConnected = true;
        check(FirstConnectFlow.evaluate(input).blocker
                        == FirstConnectFlow.ConnectBlocker.CONNECTED_UNIDENTIFIED,
                "官方已连但未抓到地址时提示断开重连");
    }

    private static void permissionRevocationRollsBackStep() {
        FirstConnectFlow.Input input = new FirstConnectFlow.Input();
        input.hasGarageProfile = true;
        input.permissionsReady = false;
        FirstConnectFlow.State state = FirstConnectFlow.evaluate(input);
        check(state.step == FirstConnectFlow.Step.PERMISSIONS,
                "权限被撤销且未学到地址时真实回退到第2步");
    }

    private static void singleInstalledBrandIsSuggestedByDefault() {
        check(FirstConnectFlow.defaultBrandSuggestion(false, false, true, false)
                        == OfficialBrandPolicy.Brand.LYNKCO,
                "仅装领克时默认预选领克");
        check(FirstConnectFlow.defaultBrandSuggestion(false, false, false, true)
                        == OfficialBrandPolicy.Brand.GEOMETRY,
                "仅装几何时默认预选几何");
        check(FirstConnectFlow.defaultBrandSuggestion(true, true, false, false)
                        == OfficialBrandPolicy.Brand.AUTO,
                "装多个官方端时默认自动识别");
        check(FirstConnectFlow.defaultBrandSuggestion(false, false, false, false)
                        == OfficialBrandPolicy.Brand.AUTO,
                "未装官方端时默认自动识别");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
