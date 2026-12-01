package com.luca.geelykeyradar;

import java.util.List;

/** 多官方客户端（吉利汽车 / 吉利银河 / 领克 / 吉利几何）路由、兜底与通知隔离纯 Java 回归。 */
public final class OfficialBrandPolicyTest {
    public static void main(String[] args) {
        vehicleBrandOverridesGlobalAutoMode();
        autoModeFallsBackToInstalledAndMultiWake();
        notificationFilterIsolatesWhenPinned();
        serviceAndWidgetCapabilitiesMatchReverseFindings();
        presetsCoverAllFourBrands();
        System.out.println("OfficialBrandPolicyTest passed");
    }

    private static void vehicleBrandOverridesGlobalAutoMode() {
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.GALAXY,
                        true, true, true, true)
                == OfficialBrandPolicy.Brand.GALAXY,
                "四端都装时，银河车型应直连银河 App");
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.CONSUMER,
                        true, true, true, true)
                == OfficialBrandPolicy.Brand.CONSUMER,
                "四端都装时，吉利汽车车型应直连吉利汽车 App");
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.LYNKCO,
                        true, true, true, true)
                == OfficialBrandPolicy.Brand.LYNKCO,
                "四端都装时，领克车型应直连领克 App");
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.GEOMETRY,
                        true, true, true, true)
                == OfficialBrandPolicy.Brand.GEOMETRY,
                "四端都装时，几何车型应直连吉利几何 App");
        check(OfficialBrandPolicy.ACTION_MIUI_CONSUMER.equals(
                        OfficialBrandPolicy.miuiActionForPackage(OfficialBrandPolicy.PKG_CONSUMER)),
                "吉利汽车包名应匹配 consumer action");
        check(OfficialBrandPolicy.ACTION_MIUI_GALAXY.equals(
                        OfficialBrandPolicy.miuiActionForPackage(OfficialBrandPolicy.PKG_GALAXY)),
                "银河包名应匹配 geometry action");
        check(OfficialBrandPolicy.ACTION_MIUI_GALAXY.equals(
                        OfficialBrandPolicy.miuiActionForPackage(OfficialBrandPolicy.PKG_LYNKCO)),
                "领克包名应匹配 geometry action");
        check(OfficialBrandPolicy.ACTION_MIUI_GALAXY.equals(
                        OfficialBrandPolicy.miuiActionForPackage(OfficialBrandPolicy.PKG_GEOMETRY)),
                "吉利几何包名应匹配 geometry action");
    }

    private static void autoModeFallsBackToInstalledAndMultiWake() {
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.AUTO,
                        false, true, false, false)
                == OfficialBrandPolicy.Brand.GALAXY,
                "只装银河时 AUTO 应自动选用银河 App");
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.AUTO,
                        false, false, true, false)
                == OfficialBrandPolicy.Brand.LYNKCO,
                "只装领克时 AUTO 应自动选用领克 App");
        check(OfficialBrandPolicy.resolveTargetBrand(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.AUTO,
                        false, false, false, true)
                == OfficialBrandPolicy.Brand.GEOMETRY,
                "只装吉利几何时 AUTO 应自动选用几何 App");

        OfficialBrandPolicy.Brand primary = OfficialBrandPolicy.resolveTargetBrand(
                OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.AUTO,
                true, true, true, true);
        List<OfficialBrandPolicy.Brand> fallbacks = OfficialBrandPolicy.autoFallbackBrands(
                primary, OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.Brand.AUTO,
                true, true, true, true);
        check(primary == OfficialBrandPolicy.Brand.CONSUMER
                        && fallbacks.size() == 3
                        && fallbacks.contains(OfficialBrandPolicy.Brand.GALAXY)
                        && fallbacks.contains(OfficialBrandPolicy.Brand.LYNKCO)
                        && fallbacks.contains(OfficialBrandPolicy.Brand.GEOMETRY),
                "四端都装且未标定车型品牌时，1.2s 无 ACL 兜底应补拉其余已装官方端");
        check(OfficialBrandPolicy.autoFallbackBrands(
                        OfficialBrandPolicy.Brand.LYNKCO, OfficialBrandPolicy.Brand.AUTO,
                        OfficialBrandPolicy.Brand.LYNKCO, true, true, true, true).isEmpty(),
                "已标定为领克的车辆不得盲目补拉其他品牌");
    }

    private static void notificationFilterIsolatesWhenPinned() {
        check(OfficialBrandPolicy.shouldAcceptNotification(
                        OfficialBrandPolicy.Brand.LYNKCO, OfficialBrandPolicy.PKG_LYNKCO),
                "锁定领克时接受领克通知");
        check(!OfficialBrandPolicy.shouldAcceptNotification(
                        OfficialBrandPolicy.Brand.LYNKCO, OfficialBrandPolicy.PKG_GEOMETRY),
                "锁定领克时屏蔽几何通知避免未连接覆盖");
        check(OfficialBrandPolicy.shouldAcceptNotification(
                        OfficialBrandPolicy.Brand.GEOMETRY, OfficialBrandPolicy.PKG_GEOMETRY),
                "锁定几何时接受几何通知");
        check(OfficialBrandPolicy.shouldAcceptNotification(
                        OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.PKG_CONSUMER)
                        && OfficialBrandPolicy.shouldAcceptNotification(
                                OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.PKG_GALAXY)
                        && OfficialBrandPolicy.shouldAcceptNotification(
                                OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.PKG_LYNKCO)
                        && OfficialBrandPolicy.shouldAcceptNotification(
                                OfficialBrandPolicy.Brand.AUTO, OfficialBrandPolicy.PKG_GEOMETRY),
                "AUTO 多车模式下四家官方通知都应能识别");
        check(!OfficialBrandPolicy.shouldAcceptNotification(
                        OfficialBrandPolicy.Brand.AUTO, "com.example.other"),
                "非官方包名不得被当作钥匙通知");
    }

    private static void serviceAndWidgetCapabilitiesMatchReverseFindings() {
        check(OfficialBrandPolicy.DK_LEGACY_SERVICE_CLASS.equals(
                        OfficialBrandPolicy.dkServiceClassForPackage(OfficialBrandPolicy.PKG_GEOMETRY)),
                "吉利几何应匹配旧代 DigtalKeyService");
        check(OfficialBrandPolicy.DK_BG_SERVICE_CLASS.equals(
                        OfficialBrandPolicy.dkServiceClassForPackage(OfficialBrandPolicy.PKG_LYNKCO)),
                "领克应匹配 SNC DigitalKeyBgService");
        check(OfficialBrandPolicy.supportsWidgetFallback(OfficialBrandPolicy.PKG_CONSUMER)
                        && OfficialBrandPolicy.supportsWidgetFallback(OfficialBrandPolicy.PKG_GALAXY),
                "吉利汽车与银河应保留官方小组件备用");
        check(!OfficialBrandPolicy.supportsWidgetFallback(OfficialBrandPolicy.PKG_LYNKCO)
                        && !OfficialBrandPolicy.supportsWidgetFallback(OfficialBrandPolicy.PKG_GEOMETRY),
                "领克与几何不应误绑 WgProviderMiddle");
        check("领克".equals(OfficialBrandPolicy.shortAppNameForPackage(OfficialBrandPolicy.PKG_LYNKCO))
                        && "几何".equals(OfficialBrandPolicy.shortAppNameForPackage(OfficialBrandPolicy.PKG_GEOMETRY)),
                "品牌简称映射正确");
        check(OfficialBrandPolicy.parseBrand("lynkco") == OfficialBrandPolicy.Brand.LYNKCO
                        && OfficialBrandPolicy.parseBrand("geometry") == OfficialBrandPolicy.Brand.GEOMETRY,
                "品牌字符串解析兼容大小写");
    }

    private static void presetsCoverAllFourBrands() {
        boolean hasConsumer = false;
        boolean hasGalaxy = false;
        boolean hasLynkco = false;
        boolean hasGeometry = false;
        for (OfficialBrandPolicy.ModelPreset preset : OfficialBrandPolicy.PRESETS) {
            if (preset.brand == OfficialBrandPolicy.Brand.CONSUMER) hasConsumer = true;
            if (preset.brand == OfficialBrandPolicy.Brand.GALAXY) hasGalaxy = true;
            if (preset.brand == OfficialBrandPolicy.Brand.LYNKCO) hasLynkco = true;
            if (preset.brand == OfficialBrandPolicy.Brand.GEOMETRY) hasGeometry = true;
        }
        check(hasConsumer && hasGalaxy && hasLynkco && hasGeometry,
                "车型预设必须同时包含吉利汽车、吉利银河、领克与吉利几何");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
