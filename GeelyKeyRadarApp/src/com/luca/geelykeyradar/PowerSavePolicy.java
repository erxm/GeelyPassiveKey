package com.luca.geelykeyradar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 智能省电模式策略（纯 Java）：
 * 仅在“离车无信号且息屏”时降频蓝牙扫描、后台 tick、近距传感器与跨端保活，
 * 一旦亮屏、收到本车任意广播、建立连接或有待发车控，立即切回全速状态，不牺牲解闭锁响应。
 */
final class PowerSavePolicy {
    enum ScanPowerMode {
        LOW_LATENCY,
        BALANCED
    }

    static final long AWAY_IDLE_DELAY_MS = 3 * 60 * 1000L;
    static final long PROXIMITY_DETACH_DELAY_MS = 60 * 1000L;
    static final long PROXIMITY_FAST_APPLY_WINDOW_MS = 1_500L;
    static final long PROXIMITY_FAST_APPLY_DELAY_MS = 100L;
    static final long PROXIMITY_STEADY_APPLY_DELAY_MS = 800L;
    static final long NORMAL_TICK_INTERVAL_MS = 500L;
    static final long AWAY_TICK_INTERVAL_MS = 3000L;
    static final long NORMAL_GATT_POLL_MS = 500L;
    static final long DRIVING_GATT_POLL_MS = 2000L;
    static final long NORMAL_WAKE_LOCK_NEAR_MS = 5 * 60 * 1000L;
    static final long POWER_SAVE_WAKE_LOCK_NEAR_MS = 90 * 1000L;
    static final long NORMAL_WAKE_LOCK_BOOTSTRAP_MS = 45 * 1000L;
    static final long POWER_SAVE_WAKE_LOCK_BOOTSTRAP_MS = 10 * 1000L;
    static final long NORMAL_WIDGET_POLL_MS = 1200L;
    static final long AWAY_WIDGET_POLL_MS = 5000L;

    private PowerSavePolicy() {
    }

    /** 是否已进入“离车息屏空闲期”（至少持续 3 分钟无任何车辆信号/连接/交互）。 */
    static boolean isAwayIdle(boolean powerSaveEnabled, boolean serviceEnabled, boolean screenOn,
                              boolean officialConnected, boolean gattConnected,
                              boolean pendingControl, boolean wakeActive,
                              long lastVehicleActivityAtMs, long lastInteractiveAtMs,
                              long screenOffSinceMs, long nowMs) {
        if (!powerSaveEnabled || !serviceEnabled || screenOn
                || officialConnected || gattConnected || pendingControl || wakeActive) {
            return false;
        }
        long recentActiveAt = Math.max(lastVehicleActivityAtMs, lastInteractiveAtMs);
        if (recentActiveAt > 0L) {
            return nowMs >= recentActiveAt && (nowMs - recentActiveAt) >= AWAY_IDLE_DELAY_MS;
        }
        if (screenOffSinceMs > 0L) {
            return nowMs >= screenOffSinceMs && (nowMs - screenOffSinceMs) >= AWAY_IDLE_DELAY_MS;
        }
        return false;
    }

    static ScanPowerMode desiredScanPowerMode(boolean powerSaveEnabled, boolean serviceEnabled,
                                              boolean screenOn, boolean officialConnected,
                                              boolean gattConnected, boolean pendingControl,
                                              boolean wakeActive, long lastVehicleActivityAtMs,
                                              long lastInteractiveAtMs, long screenOffSinceMs,
                                              long nowMs) {
        return isAwayIdle(powerSaveEnabled, serviceEnabled, screenOn, officialConnected,
                gattConnected, pendingControl, wakeActive,
                lastVehicleActivityAtMs, lastInteractiveAtMs, screenOffSinceMs, nowMs)
                ? ScanPowerMode.BALANCED : ScanPowerMode.LOW_LATENCY;
    }

    static long tickIntervalMs(boolean powerSaveEnabled, boolean serviceEnabled, boolean screenOn,
                               boolean officialConnected, boolean gattConnected,
                               boolean pendingControl, boolean wakeActive,
                               long lastVehicleActivityAtMs, long lastInteractiveAtMs,
                               long screenOffSinceMs, long nowMs) {
        if (!serviceEnabled) return 1000L;
        return isAwayIdle(powerSaveEnabled, true, screenOn, officialConnected,
                gattConnected, pendingControl, wakeActive,
                lastVehicleActivityAtMs, lastInteractiveAtMs, screenOffSinceMs, nowMs)
                ? AWAY_TICK_INTERVAL_MS : NORMAL_TICK_INTERVAL_MS;
    }

    static long gattPollIntervalMs(boolean powerSaveEnabled, boolean driving) {
        return powerSaveEnabled && driving ? DRIVING_GATT_POLL_MS : NORMAL_GATT_POLL_MS;
    }

    static long widgetPollIntervalMs(boolean powerSaveEnabled, boolean awayIdle) {
        return powerSaveEnabled && awayIdle ? AWAY_WIDGET_POLL_MS : NORMAL_WIDGET_POLL_MS;
    }

    static long wakeLockNearMs(boolean powerSaveEnabled) {
        return powerSaveEnabled ? POWER_SAVE_WAKE_LOCK_NEAR_MS : NORMAL_WAKE_LOCK_NEAR_MS;
    }

    static long wakeLockBootstrapMs(boolean powerSaveEnabled) {
        return powerSaveEnabled ? POWER_SAVE_WAKE_LOCK_BOOTSTRAP_MS : NORMAL_WAKE_LOCK_BOOTSTRAP_MS;
    }

    /** 刚恢复监听近距传感器时缩短首帧确认延迟，避免首次 GATT RSSI 读不到口袋补偿。 */
    static long proximityApplyDelayMs(long registeredAtMs, long nowMs) {
        if (registeredAtMs > 0L && nowMs >= registeredAtMs
                && (nowMs - registeredAtMs) < PROXIMITY_FAST_APPLY_WINDOW_MS) {
            return PROXIMITY_FAST_APPLY_DELAY_MS;
        }
        return PROXIMITY_STEADY_APPLY_DELAY_MS;
    }

    /** 省电模式下离车 60 秒即注销近距离传感器监听，见车或已连接时立即保持注册。 */
    static boolean shouldKeepProximityListener(boolean powerSaveEnabled, boolean serviceEnabled,
                                               boolean officialConnected, boolean gattConnected,
                                               long lastVehicleActivityAtMs, long nowMs) {
        if (!serviceEnabled) return false;
        if (!powerSaveEnabled) return true;
        if (officialConnected || gattConnected) return true;
        return lastVehicleActivityAtMs > 0L
                && nowMs >= lastVehicleActivityAtMs
                && (nowMs - lastVehicleActivityAtMs) < PROXIMITY_DETACH_DELAY_MS;
    }

    /**
     * 计算当前应绑定保活的官方端列表：
     * - 指定单品牌时仅绑该品牌；
     * - AUTO 模式下，若开启省电模式且车库中已启用车辆均已明确品牌，仅按车库实际品牌保活，避免拉起未使用的车企 App；
     * - 否则保活全部已安装官方端。
     */
    static List<OfficialBrandPolicy.Brand> keepAliveBrands(
            boolean powerSaveEnabled, OfficialBrandPolicy.Brand brandMode,
            List<VehicleProfile> enabledProfiles,
            boolean consumerInstalled, boolean galaxyInstalled,
            boolean lynkcoInstalled, boolean geometryInstalled) {
        OfficialBrandPolicy.Brand mode = brandMode == null ? OfficialBrandPolicy.Brand.AUTO : brandMode;
        if (mode != OfficialBrandPolicy.Brand.AUTO) {
            return isInstalled(mode, consumerInstalled, galaxyInstalled, lynkcoInstalled, geometryInstalled)
                    ? Collections.singletonList(mode) : Collections.emptyList();
        }
        Set<OfficialBrandPolicy.Brand> targeted = new LinkedHashSet<>();
        boolean hasAutoProfile = false;
        if (enabledProfiles != null) {
            for (VehicleProfile profile : enabledProfiles) {
                if (profile == null || !profile.enabled) continue;
                if (profile.brand == OfficialBrandPolicy.Brand.AUTO) {
                    hasAutoProfile = true;
                } else if (isInstalled(profile.brand, consumerInstalled, galaxyInstalled,
                        lynkcoInstalled, geometryInstalled)) {
                    targeted.add(profile.brand);
                }
            }
        }
        if (powerSaveEnabled && !hasAutoProfile && !targeted.isEmpty()) {
            return new ArrayList<>(targeted);
        }
        List<OfficialBrandPolicy.Brand> all = new ArrayList<>();
        if (consumerInstalled) all.add(OfficialBrandPolicy.Brand.CONSUMER);
        if (galaxyInstalled) all.add(OfficialBrandPolicy.Brand.GALAXY);
        if (lynkcoInstalled) all.add(OfficialBrandPolicy.Brand.LYNKCO);
        if (geometryInstalled) all.add(OfficialBrandPolicy.Brand.GEOMETRY);
        return all;
    }

    private static boolean isInstalled(OfficialBrandPolicy.Brand brand,
                                       boolean consumer, boolean galaxy,
                                       boolean lynkco, boolean geometry) {
        if (brand == OfficialBrandPolicy.Brand.CONSUMER) return consumer;
        if (brand == OfficialBrandPolicy.Brand.GALAXY) return galaxy;
        if (brand == OfficialBrandPolicy.Brand.LYNKCO) return lynkco;
        if (brand == OfficialBrandPolicy.Brand.GEOMETRY) return geometry;
        return false;
    }
}
