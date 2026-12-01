package com.luca.geelykeyradar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 吉利汽车（com.geely.consumer）、吉利银河（com.geelygalaxy.customer）、
 * 领克（com.lynkco.customer）与吉利几何（com.geely.newenergy）多官方客户端路由与车型预设策略。
 * 纯 Java 逻辑，不依赖 Android Context，便于单测直接验证多端匹配、兜底唤醒和通知隔离规则。
 */
final class OfficialBrandPolicy {
    enum Brand {
        AUTO,
        CONSUMER,
        GALAXY,
        LYNKCO,
        GEOMETRY
    }

    static final class ModelPreset {
        final Brand brand;
        final String modelName;

        ModelPreset(Brand brand, String modelName) {
            this.brand = brand;
            this.modelName = modelName;
        }
    }

    static final String PKG_CONSUMER = "com.geely.consumer";
    static final String PKG_GALAXY = "com.geelygalaxy.customer";
    static final String PKG_LYNKCO = "com.lynkco.customer";
    static final String PKG_GEOMETRY = "com.geely.newenergy";

    static final String ACTION_MIUI_CONSUMER = "com.geely.consumer.miuiservice.action";
    static final String ACTION_MIUI_GALAXY = "com.geely.geometry.miuiservice.action";
    static final String ACTION_DK_START = "com.zeekr.snc.service.action.DK_START";

    static final String MIUI_SERVICE_CLASS = "com.ecarx.blekey.thirdadapter.service.MiuiService";
    static final String DK_BG_SERVICE_CLASS = "com.geely.snc.digitalkey.base.service.DigitalKeyBgService";
    static final String DK_LEGACY_SERVICE_CLASS = "com.base.bluetooth.dk.service.DigtalKeyService";

    static final String WIDGET_PROVIDER_GALAXY = "com.geely.galaxy.car.weight.appwidget.WgProviderMiddle";
    static final String WIDGET_PROVIDER_CONSUMER = "com.geely.consumer.carcontrol.widget.appwidget.Wg_Middle";

    static final List<ModelPreset> PRESETS = Collections.unmodifiableList(Arrays.asList(
            new ModelPreset(Brand.CONSUMER, "星越L"),
            new ModelPreset(Brand.CONSUMER, "博越L"),
            new ModelPreset(Brand.CONSUMER, "星瑞"),
            new ModelPreset(Brand.CONSUMER, "帝豪"),
            new ModelPreset(Brand.CONSUMER, "缤越"),
            new ModelPreset(Brand.CONSUMER, "豪越L"),
            new ModelPreset(Brand.GALAXY, "银河E5"),
            new ModelPreset(Brand.GALAXY, "银河E8"),
            new ModelPreset(Brand.GALAXY, "银河L7"),
            new ModelPreset(Brand.GALAXY, "银河L6"),
            new ModelPreset(Brand.GALAXY, "银河星舰7"),
            new ModelPreset(Brand.GALAXY, "银河A7"),
            new ModelPreset(Brand.GALAXY, "星愿"),
            new ModelPreset(Brand.GALAXY, "熊猫"),
            new ModelPreset(Brand.LYNKCO, "领克01"),
            new ModelPreset(Brand.LYNKCO, "领克03"),
            new ModelPreset(Brand.LYNKCO, "领克06"),
            new ModelPreset(Brand.LYNKCO, "领克07"),
            new ModelPreset(Brand.LYNKCO, "领克08"),
            new ModelPreset(Brand.LYNKCO, "领克09"),
            new ModelPreset(Brand.LYNKCO, "领克Z10"),
            new ModelPreset(Brand.LYNKCO, "领克Z20"),
            new ModelPreset(Brand.LYNKCO, "领克900"),
            new ModelPreset(Brand.GEOMETRY, "几何A"),
            new ModelPreset(Brand.GEOMETRY, "几何C"),
            new ModelPreset(Brand.GEOMETRY, "几何E"),
            new ModelPreset(Brand.GEOMETRY, "几何G6"),
            new ModelPreset(Brand.GEOMETRY, "几何M6")
    ));

    private OfficialBrandPolicy() {
    }

    static Brand parseBrand(String raw) {
        if (raw == null) return Brand.AUTO;
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("CONSUMER".equals(norm) || "GEELY".equals(norm)) return Brand.CONSUMER;
        if ("GALAXY".equals(norm)) return Brand.GALAXY;
        if ("LYNKCO".equals(norm) || "LYNK".equals(norm)) return Brand.LYNKCO;
        if ("GEOMETRY".equals(norm) || "GEO".equals(norm)) return Brand.GEOMETRY;
        return Brand.AUTO;
    }

    static boolean isOfficialPackage(String pkg) {
        return PKG_CONSUMER.equals(pkg)
                || PKG_GALAXY.equals(pkg)
                || PKG_LYNKCO.equals(pkg)
                || PKG_GEOMETRY.equals(pkg);
    }

    static Brand brandForPackage(String pkg) {
        if (PKG_CONSUMER.equals(pkg)) return Brand.CONSUMER;
        if (PKG_GALAXY.equals(pkg)) return Brand.GALAXY;
        if (PKG_LYNKCO.equals(pkg)) return Brand.LYNKCO;
        if (PKG_GEOMETRY.equals(pkg)) return Brand.GEOMETRY;
        return Brand.AUTO;
    }

    static String packageForBrand(Brand brand) {
        if (brand == Brand.GALAXY) return PKG_GALAXY;
        if (brand == Brand.LYNKCO) return PKG_LYNKCO;
        if (brand == Brand.GEOMETRY) return PKG_GEOMETRY;
        return PKG_CONSUMER;
    }

    static String miuiActionForPackage(String pkg) {
        return PKG_CONSUMER.equals(pkg) ? ACTION_MIUI_CONSUMER : ACTION_MIUI_GALAXY;
    }

    static String dkServiceClassForPackage(String pkg) {
        return PKG_GEOMETRY.equals(pkg) ? DK_LEGACY_SERVICE_CLASS : DK_BG_SERVICE_CLASS;
    }

    static boolean supportsWidgetFallback(Brand brand) {
        return brand == Brand.CONSUMER || brand == Brand.GALAXY;
    }

    static boolean supportsWidgetFallback(String pkg) {
        return PKG_CONSUMER.equals(pkg) || PKG_GALAXY.equals(pkg);
    }

    static String widgetProviderForPackage(String pkg) {
        return PKG_CONSUMER.equals(pkg) ? WIDGET_PROVIDER_CONSUMER : WIDGET_PROVIDER_GALAXY;
    }

    static String displayNameForBrand(Brand brand) {
        if (brand == Brand.CONSUMER) return "吉利汽车 App";
        if (brand == Brand.GALAXY) return "银河 App";
        if (brand == Brand.LYNKCO) return "领克 App";
        if (brand == Brand.GEOMETRY) return "吉利几何 App";
        return "多品牌自动（吉利 / 银河 / 领克 / 几何）";
    }

    static String shortLabel(Brand brand) {
        if (brand == Brand.CONSUMER) return "吉利汽车";
        if (brand == Brand.GALAXY) return "吉利银河";
        if (brand == Brand.LYNKCO) return "领克";
        if (brand == Brand.GEOMETRY) return "吉利几何";
        return "自动识别";
    }

    static String shortAppNameForPackage(String pkg) {
        if (PKG_CONSUMER.equals(pkg)) return "吉利汽车";
        if (PKG_LYNKCO.equals(pkg)) return "领克";
        if (PKG_GEOMETRY.equals(pkg)) return "几何";
        return "银河";
    }

    static Brand resolveTargetBrand(Brand userMode, Brand vehicleBrand,
                                    boolean consumerInstalled, boolean galaxyInstalled) {
        return resolveTargetBrand(userMode, vehicleBrand,
                consumerInstalled, galaxyInstalled, false, false);
    }

    /**
     * 解析本次应唤醒的官方客户端：
     * 1) 已识别/选定车辆自带明确品牌时优先走车辆品牌；
     * 2) 否则参考全局模式；
     * 3) 若处于 AUTO 模式，优先选本机实际已安装的客户端（多装时先尝试首端，1.2s 无 ACL 再补唤醒其余已装官方端）。
     */
    static Brand resolveTargetBrand(Brand userMode, Brand vehicleBrand,
                                    boolean consumerInstalled, boolean galaxyInstalled,
                                    boolean lynkcoInstalled, boolean geometryInstalled) {
        Brand mode = userMode == null ? Brand.AUTO : userMode;
        Brand car = vehicleBrand == null ? Brand.AUTO : vehicleBrand;
        if (car != Brand.AUTO) {
            if (isInstalledFlag(car, consumerInstalled, galaxyInstalled, lynkcoInstalled, geometryInstalled)) {
                return car;
            }
            if (mode == Brand.AUTO) {
                Brand first = firstInstalledBrand(consumerInstalled, galaxyInstalled, lynkcoInstalled, geometryInstalled);
                if (first != null) return first;
            }
            return car;
        }
        if (mode != Brand.AUTO) return mode;
        Brand first = firstInstalledBrand(consumerInstalled, galaxyInstalled, lynkcoInstalled, geometryInstalled);
        return first != null ? first : Brand.CONSUMER;
    }

    /** 自动双品牌模式下且双端都已安装时，主唤醒无 ACL 后可补拉另一家官方端。 */
    static Brand secondaryAutoBrand(Brand primary, Brand userMode, Brand vehicleBrand,
                                    boolean consumerInstalled, boolean galaxyInstalled) {
        List<Brand> list = autoFallbackBrands(primary, userMode, vehicleBrand,
                consumerInstalled, galaxyInstalled, false, false);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 自动多品牌模式下，1.2s 无 ACL 时依次补拉除 primary 外其余已安装的官方端。 */
    static List<Brand> autoFallbackBrands(Brand primary, Brand userMode, Brand vehicleBrand,
                                          boolean consumerInstalled, boolean galaxyInstalled,
                                          boolean lynkcoInstalled, boolean geometryInstalled) {
        Brand mode = userMode == null ? Brand.AUTO : userMode;
        Brand car = vehicleBrand == null ? Brand.AUTO : vehicleBrand;
        if (mode != Brand.AUTO || car != Brand.AUTO) return Collections.emptyList();
        List<Brand> result = new ArrayList<>();
        if (consumerInstalled && primary != Brand.CONSUMER) result.add(Brand.CONSUMER);
        if (galaxyInstalled && primary != Brand.GALAXY) result.add(Brand.GALAXY);
        if (lynkcoInstalled && primary != Brand.LYNKCO) result.add(Brand.LYNKCO);
        if (geometryInstalled && primary != Brand.GEOMETRY) result.add(Brand.GEOMETRY);
        return result;
    }

    /**
     * 决定通知监听是否应处理来自该包名的通知：
     * - 用户/当前会话锁定单品牌时，只接收该品牌通知，防止另一家常驻“未连接”覆盖；
     * - AUTO 模式下全部已支持官方端通知均可接收（实际优先级由活跃连接状态保护）。
     */
    static boolean shouldAcceptNotification(Brand filterBrand, String pkg) {
        if (!isOfficialPackage(pkg)) return false;
        if (filterBrand == Brand.CONSUMER) return PKG_CONSUMER.equals(pkg);
        if (filterBrand == Brand.GALAXY) return PKG_GALAXY.equals(pkg);
        if (filterBrand == Brand.LYNKCO) return PKG_LYNKCO.equals(pkg);
        if (filterBrand == Brand.GEOMETRY) return PKG_GEOMETRY.equals(pkg);
        return true;
    }

    private static boolean isInstalledFlag(Brand brand, boolean consumer, boolean galaxy,
                                           boolean lynkco, boolean geometry) {
        if (brand == Brand.CONSUMER) return consumer;
        if (brand == Brand.GALAXY) return galaxy;
        if (brand == Brand.LYNKCO) return lynkco;
        if (brand == Brand.GEOMETRY) return geometry;
        return false;
    }

    private static Brand firstInstalledBrand(boolean consumer, boolean galaxy,
                                             boolean lynkco, boolean geometry) {
        if (consumer) return Brand.CONSUMER;
        if (galaxy) return Brand.GALAXY;
        if (lynkco) return Brand.LYNKCO;
        if (geometry) return Brand.GEOMETRY;
        return null;
    }
}
