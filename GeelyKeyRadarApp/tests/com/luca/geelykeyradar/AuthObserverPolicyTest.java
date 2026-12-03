package com.luca.geelykeyradar;

/** 旁路 GATT 观察延迟的纯逻辑回归，确保只对明确近场解锁让路。 */
public final class AuthObserverPolicyTest {
    public static void main(String[] args) {
        learnedNearUnlockYieldsToOfficialAuth();
        weakOrUnlearnedApproachKeepsDefaultObserver();
        System.out.println("AuthObserverPolicyTest passed");
    }

    private static void learnedNearUnlockYieldsToOfficialAuth() {
        AuthObserverPolicy.Decision decision = AuthObserverPolicy.decide(true, true, -69, -75f);
        check(decision.delayMs == AuthObserverPolicy.NEAR_UNLOCK_YIELD_MS,
                "已学习车辆首包已过解锁阈值时必须延迟旁路 GATT");
        check(decision.reason == AuthObserverPolicy.Reason.YIELD_TO_OFFICIAL_AUTH,
                "近场让路原因必须可诊断");
        check(AuthObserverPolicy.decide(true, true, -75, -75f).delayMs
                        == AuthObserverPolicy.NEAR_UNLOCK_YIELD_MS,
                "恰好达到阈值也应让官方鉴权先行");
    }

    private static void weakOrUnlearnedApproachKeepsDefaultObserver() {
        check(AuthObserverPolicy.decide(true, true, -88, -75f).delayMs
                        == AuthObserverPolicy.DEFAULT_DELAY_MS,
                "弱信号接近仍需保留原旁路鉴权观察");
        check(AuthObserverPolicy.decide(false, true, -60, -75f).delayMs
                        == AuthObserverPolicy.DEFAULT_DELAY_MS,
                "身份未学习时不得延后，避免影响首次识别");
        check(AuthObserverPolicy.decide(true, false, -60, -75f).delayMs
                        == AuthObserverPolicy.DEFAULT_DELAY_MS,
                "自动解锁关闭时不应改变原有观察策略");
        check(AuthObserverPolicy.decide(true, true, -127, -75f).delayMs
                        == AuthObserverPolicy.DEFAULT_DELAY_MS,
                "没有有效广播样本时不得按近场处理");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
