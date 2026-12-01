package com.luca.geelykeyradar;

/**
 * 首次连接引导的状态机与决策逻辑（纯 Java）：
 * 根据真实车库档案、权限审计与当前蓝牙/通知连接状态推进 1~4 步，不依赖虚假“我已完成”勾选。
 */
final class FirstConnectFlow {
    enum Step {
        SELECT_VEHICLE(1, "选择车型与品牌"),
        PERMISSIONS(2, "开启必要权限"),
        CONNECT_LEARN(3, "首次连车学身份"),
        COMPLETED(4, "首连完成");

        final int number;
        final String title;

        Step(int number, String title) {
            this.number = number;
            this.title = title;
        }
    }

    enum ConnectBlocker {
        NONE,
        NO_OFFICIAL_APP,
        SIGNAL_MISSING,
        WAITING_OFFICIAL_CONNECT,
        OFFICIAL_NO_NOTIFICATION,
        CONNECTED_UNIDENTIFIED
    }

    static final class Input {
        boolean hasGarageProfile;
        boolean hasLearnedAddress;
        boolean anyGarageLearnedAddress;
        boolean permissionsReady;
        boolean officialAppInstalled;
        boolean signalFresh;
        boolean officialConnected;
        boolean systemCarConnectedNoNotification;
        boolean onboardingCompleted;
        boolean onboardingDismissed;
    }

    static final class State {
        final Step step;
        final ConnectBlocker blocker;
        final boolean step1VehicleDone;
        final boolean step2PermissionsDone;
        final boolean step3SignalSeen;
        final boolean step3OfficialConnected;
        final boolean step3AddressLearned;
        final boolean canTestControl;
        final boolean shouldShowResumeBanner;

        State(Step step, ConnectBlocker blocker, boolean step1VehicleDone,
              boolean step2PermissionsDone, boolean step3SignalSeen,
              boolean step3OfficialConnected, boolean step3AddressLearned,
              boolean canTestControl, boolean shouldShowResumeBanner) {
            this.step = step;
            this.blocker = blocker;
            this.step1VehicleDone = step1VehicleDone;
            this.step2PermissionsDone = step2PermissionsDone;
            this.step3SignalSeen = step3SignalSeen;
            this.step3OfficialConnected = step3OfficialConnected;
            this.step3AddressLearned = step3AddressLearned;
            this.canTestControl = canTestControl;
            this.shouldShowResumeBanner = shouldShowResumeBanner;
        }
    }

    private FirstConnectFlow() {
    }

    /** 老用户升级已有已学习车辆或已跳过/完成引导时，不自动打断主界面。 */
    static boolean shouldAutoLaunch(boolean onboardingCompleted, boolean onboardingDismissed,
                                    boolean anyGarageLearnedAddress) {
        return !onboardingCompleted && !onboardingDismissed && !anyGarageLearnedAddress;
    }

    /** 若手机只装了某一家官方客户端，自动预选该品牌以减少首连操作。 */
    static OfficialBrandPolicy.Brand defaultBrandSuggestion(
            boolean consumerInstalled, boolean galaxyInstalled,
            boolean lynkcoInstalled, boolean geometryInstalled) {
        int count = (consumerInstalled ? 1 : 0)
                + (galaxyInstalled ? 1 : 0)
                + (lynkcoInstalled ? 1 : 0)
                + (geometryInstalled ? 1 : 0);
        if (count == 1) {
            if (consumerInstalled) return OfficialBrandPolicy.Brand.CONSUMER;
            if (galaxyInstalled) return OfficialBrandPolicy.Brand.GALAXY;
            if (lynkcoInstalled) return OfficialBrandPolicy.Brand.LYNKCO;
            if (geometryInstalled) return OfficialBrandPolicy.Brand.GEOMETRY;
        }
        return OfficialBrandPolicy.Brand.AUTO;
    }

    static State evaluate(Input input) {
        Input safe = input == null ? new Input() : input;
        boolean step3AddressLearned = safe.hasLearnedAddress || safe.anyGarageLearnedAddress;
        boolean step1VehicleDone = safe.hasGarageProfile || step3AddressLearned;
        boolean step2PermissionsDone = safe.permissionsReady;

        Step step;
        if (step3AddressLearned) {
            step = Step.COMPLETED;
        } else if (!step1VehicleDone) {
            step = Step.SELECT_VEHICLE;
        } else if (!step2PermissionsDone) {
            step = Step.PERMISSIONS;
        } else {
            step = Step.CONNECT_LEARN;
        }

        ConnectBlocker blocker = ConnectBlocker.NONE;
        if (step == Step.CONNECT_LEARN) {
            if (!safe.officialAppInstalled) {
                blocker = ConnectBlocker.NO_OFFICIAL_APP;
            } else if (safe.systemCarConnectedNoNotification) {
                blocker = ConnectBlocker.OFFICIAL_NO_NOTIFICATION;
            } else if (safe.officialConnected) {
                blocker = ConnectBlocker.CONNECTED_UNIDENTIFIED;
            } else if (safe.signalFresh) {
                blocker = ConnectBlocker.WAITING_OFFICIAL_CONNECT;
            } else {
                blocker = ConnectBlocker.SIGNAL_MISSING;
            }
        }

        boolean step3SignalSeen = safe.signalFresh || safe.officialConnected || step3AddressLearned;
        boolean step3OfficialConnected = safe.officialConnected || step3AddressLearned;
        boolean canTestControl = step3AddressLearned && safe.permissionsReady && safe.officialConnected;
        boolean showBanner = !safe.onboardingCompleted && !step3AddressLearned;
        return new State(step, blocker, step1VehicleDone, step2PermissionsDone,
                step3SignalSeen, step3OfficialConnected, step3AddressLearned,
                canTestControl, showBanner);
    }
}
