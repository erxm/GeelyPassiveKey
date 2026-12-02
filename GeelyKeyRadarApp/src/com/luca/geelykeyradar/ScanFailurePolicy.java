package com.luca.geelykeyradar;

/** Android ScanCallback 错误码的恢复强度与重试间隔。 */
final class ScanFailurePolicy {
    static final int ERROR_ALREADY_STARTED = 1;
    static final int ERROR_APPLICATION_REGISTRATION_FAILED = 2;
    static final int ERROR_INTERNAL = 3;
    static final int ERROR_OUT_OF_HARDWARE_RESOURCES = 5;
    static final int ERROR_SCANNING_TOO_FREQUENTLY = 6;
    static final long HARD_RESET_RETRY_MS = 3_000L;
    static final long NORMAL_RETRY_MS = 1_800L;
    static final long TOO_FREQUENT_RETRY_MS = 6_500L;

    private ScanFailurePolicy() {
    }

    /** 注册、内部错误和硬件资源耗尽必须重新取得 Adapter/Scanner 代理。 */
    static boolean requiresHardReset(int errorCode) {
        return errorCode == ERROR_APPLICATION_REGISTRATION_FAILED
                || errorCode == ERROR_INTERNAL
                || errorCode == ERROR_OUT_OF_HARDWARE_RESOURCES;
    }

    static final long HARD_RESET_STEP1_RETRY_MS = 5_000L;
    static final long HARD_RESET_STEP2_RETRY_MS = 15_000L;
    static final long HARD_RESET_MAX_RETRY_MS = 30_000L;

    static long retryDelayMs(int errorCode) {
        if (errorCode == ERROR_SCANNING_TOO_FREQUENTLY) return TOO_FREQUENT_RETRY_MS;
        if (requiresHardReset(errorCode)) return HARD_RESET_RETRY_MS;
        return NORMAL_RETRY_MS;
    }

    /** 连续失败时按次数指数级退避，避免 3s 高频重连打满系统 30s 扫描启动预算。 */
    static long retryDelayMs(int errorCode, int consecutiveFailures) {
        int count = Math.max(1, consecutiveFailures);
        if (errorCode == ERROR_SCANNING_TOO_FREQUENTLY) {
            if (count == 1) return TOO_FREQUENT_RETRY_MS;
            return count == 2 ? HARD_RESET_STEP2_RETRY_MS : HARD_RESET_MAX_RETRY_MS;
        }
        if (requiresHardReset(errorCode)) {
            if (count == 1) return HARD_RESET_STEP1_RETRY_MS;
            return count == 2 ? HARD_RESET_STEP2_RETRY_MS : HARD_RESET_MAX_RETRY_MS;
        }
        return count >= 3 ? HARD_RESET_STEP1_RETRY_MS : NORMAL_RETRY_MS;
    }
}
