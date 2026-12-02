package com.luca.geelykeyradar;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 智能省电模式策略纯 Java 回归测试。 */
public final class PowerSavePolicyTest {
    public static void main(String[] args) {
        standardModeNeverThrottles();
        awayIdleDropsScanAndTickAfterThreeMinutes();
        wakeEventsRestoreFullSpeedImmediately();
        drivingSlowsGattPollingAndAwayDetachesProximity();
        keepAliveNarrowsToGarageBrandsInPowerSave();
        proximityApplyDelayShortensRightAfterRegistration();
        System.out.println("PowerSavePolicyTest passed");
    }

    private static void standardModeNeverThrottles() {
        long now = 1_000_000L;
        check(PowerSavePolicy.desiredScanPowerMode(
                        false, true, false, false, false, false, false,
                        0L, 0L, 1_000L, now) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "未开省电模式时始终保持 LOW_LATENCY");
        check(PowerSavePolicy.tickIntervalMs(
                        false, true, false, false, false, false, false,
                        0L, 0L, 1_000L, now) == PowerSavePolicy.NORMAL_TICK_INTERVAL_MS,
                "未开省电模式时 tick 保持 500ms");
        check(PowerSavePolicy.shouldKeepProximityListener(false, true, false, false, 0L, now),
                "未开省电模式时保留原有近距传感监听");
    }

    private static void awayIdleDropsScanAndTickAfterThreeMinutes() {
        long start = 100_000L;
        long beforeThreshold = start + PowerSavePolicy.AWAY_IDLE_DELAY_MS - 1L;
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, false, false, false, false, false,
                        start, start, start, beforeThreshold) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "未满3分钟不得降频，防止短暂息屏误降档");
        long afterThreshold = start + PowerSavePolicy.AWAY_IDLE_DELAY_MS;
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, false, false, false, false, false,
                        start, start, start, afterThreshold) == PowerSavePolicy.ScanPowerMode.BALANCED,
                "离车息屏满3分钟后切入 BALANCED 省电扫描");
        check(PowerSavePolicy.tickIntervalMs(
                        true, true, false, false, false, false, false,
                        start, start, start, afterThreshold) == PowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                "离车空闲后 tick 放宽到 3000ms");
        check(PowerSavePolicy.widgetPollIntervalMs(true, true) == PowerSavePolicy.AWAY_WIDGET_POLL_MS,
                "离车空闲后小组件轮询放宽到 5000ms");
    }

    private static void wakeEventsRestoreFullSpeedImmediately() {
        long old = 100_000L;
        long now = old + 600_000L;
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, true, false, false, false, false,
                        old, now, old, now) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "亮屏瞬间立即切回 LOW_LATENCY");
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, false, false, false, false, false,
                        now, old, old, now) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "收到本车首帧广播立即切回 LOW_LATENCY");
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, false, true, false, false, false,
                        old, old, old, now) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "官方钥匙连接态保持 LOW_LATENCY");
        check(PowerSavePolicy.desiredScanPowerMode(
                        true, true, false, false, false, true, false,
                        old, old, old, now) == PowerSavePolicy.ScanPowerMode.LOW_LATENCY,
                "存在待发控制请求时保持 LOW_LATENCY");
    }

    private static void drivingSlowsGattPollingAndAwayDetachesProximity() {
        check(PowerSavePolicy.gattPollIntervalMs(true, true) == PowerSavePolicy.DRIVING_GATT_POLL_MS,
                "省电模式行驶中 GATT 轮询放宽到 2000ms");
        check(PowerSavePolicy.gattPollIntervalMs(true, false) == PowerSavePolicy.NORMAL_GATT_POLL_MS,
                "非行驶态保持 500ms 高精度测距");
        check(PowerSavePolicy.gattPollIntervalMs(false, true) == PowerSavePolicy.NORMAL_GATT_POLL_MS,
                "关闭省电时保持 500ms");

        long lastSeen = 100_000L;
        check(PowerSavePolicy.shouldKeepProximityListener(
                        true, true, false, false, lastSeen, lastSeen + 59_999L),
                "近车 60 秒内保留近距传感器");
        check(!PowerSavePolicy.shouldKeepProximityListener(
                        true, true, false, false, lastSeen, lastSeen + 60_000L),
                "离车满 60 秒卸载近距传感器监听");
        check(PowerSavePolicy.shouldKeepProximityListener(
                        true, true, true, false, 0L, 500_000L),
                "已连接车辆时必须保留近距传感器");
    }

    private static void keepAliveNarrowsToGarageBrandsInPowerSave() {
        VehicleProfile galaxy = new VehicleProfile("c1", "星愿", OfficialBrandPolicy.Brand.GALAXY,
                "星愿", null, VehicleLearningState.CONNECTED, true);
        VehicleProfile lynk = new VehicleProfile("c2", "领克08", OfficialBrandPolicy.Brand.LYNKCO,
                "领克08", null, VehicleLearningState.CONNECTED, true);
        List<OfficialBrandPolicy.Brand> narrowed = PowerSavePolicy.keepAliveBrands(
                true, OfficialBrandPolicy.Brand.AUTO, Arrays.asList(galaxy, lynk),
                true, true, true, true);
        check(narrowed.size() == 2
                        && narrowed.contains(OfficialBrandPolicy.Brand.GALAXY)
                        && narrowed.contains(OfficialBrandPolicy.Brand.LYNKCO)
                        && !narrowed.contains(OfficialBrandPolicy.Brand.CONSUMER),
                "省电模式下 AUTO 应仅保活车库实际启用车辆的官方端");

        List<OfficialBrandPolicy.Brand> standardAll = PowerSavePolicy.keepAliveBrands(
                false, OfficialBrandPolicy.Brand.AUTO, Arrays.asList(galaxy, lynk),
                true, true, true, true);
        check(standardAll.size() == 4, "未开省电时 AUTO 保活全部已安装官方端");

        VehicleProfile autoCar = new VehicleProfile("c3", "新车", OfficialBrandPolicy.Brand.AUTO,
                "", null, VehicleLearningState.UNKNOWN, true);
        List<OfficialBrandPolicy.Brand> withAuto = PowerSavePolicy.keepAliveBrands(
                true, OfficialBrandPolicy.Brand.AUTO, Collections.singletonList(autoCar),
                true, true, false, false);
        check(withAuto.size() == 2, "车库含未标定品牌车辆时仍保活全部已安装官方端");
    }

    private static void proximityApplyDelayShortensRightAfterRegistration() {
        check(PowerSavePolicy.proximityApplyDelayMs(10_000L, 10_200L)
                        == PowerSavePolicy.PROXIMITY_FAST_APPLY_DELAY_MS,
                "刚恢复近距传感监听时应快速生效口袋补偿");
        check(PowerSavePolicy.proximityApplyDelayMs(10_000L, 12_000L)
                        == PowerSavePolicy.PROXIMITY_STEADY_APPLY_DELAY_MS,
                "稳态下保持 800ms 防抖避免频繁切换");
        check(PowerSavePolicy.proximityApplyDelayMs(0L, 12_000L)
                        == PowerSavePolicy.PROXIMITY_STEADY_APPLY_DELAY_MS,
                "未记录注册时间时回退稳态防抖");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
