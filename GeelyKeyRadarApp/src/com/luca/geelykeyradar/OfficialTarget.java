package com.luca.geelykeyradar;

import android.content.Context;

/**
 * 吉利汽车（com.geely.consumer）、吉利银河（com.geelygalaxy.customer）、
 * 领克（com.lynkco.customer）与吉利几何（com.geely.newenergy）多官方客户端的 Android 运行时探测。
 */
final class OfficialTarget {
    private OfficialTarget() {
    }

    static boolean isInstalled(Context context, String pkg) {
        if (context == null || pkg == null || pkg.isEmpty()) return false;
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isConsumerInstalled(Context context) {
        return isInstalled(context, OfficialBrandPolicy.PKG_CONSUMER);
    }

    static boolean isGalaxyInstalled(Context context) {
        return isInstalled(context, OfficialBrandPolicy.PKG_GALAXY);
    }

    static boolean isLynkcoInstalled(Context context) {
        return isInstalled(context, OfficialBrandPolicy.PKG_LYNKCO);
    }

    static boolean isGeometryInstalled(Context context) {
        return isInstalled(context, OfficialBrandPolicy.PKG_GEOMETRY);
    }

    static boolean isAnyInstalled(Context context) {
        return isConsumerInstalled(context)
                || isGalaxyInstalled(context)
                || isLynkcoInstalled(context)
                || isGeometryInstalled(context);
    }

    static boolean isBrandInstalled(Context context, OfficialBrandPolicy.Brand brand) {
        if (brand == OfficialBrandPolicy.Brand.CONSUMER) return isConsumerInstalled(context);
        if (brand == OfficialBrandPolicy.Brand.GALAXY) return isGalaxyInstalled(context);
        if (brand == OfficialBrandPolicy.Brand.LYNKCO) return isLynkcoInstalled(context);
        if (brand == OfficialBrandPolicy.Brand.GEOMETRY) return isGeometryInstalled(context);
        return isAnyInstalled(context);
    }

    static OfficialBrandPolicy.Brand resolveBrand(Context context,
                                                OfficialBrandPolicy.Brand userMode,
                                                OfficialBrandPolicy.Brand vehicleBrand) {
        return OfficialBrandPolicy.resolveTargetBrand(
                userMode, vehicleBrand,
                isConsumerInstalled(context),
                isGalaxyInstalled(context),
                isLynkcoInstalled(context),
                isGeometryInstalled(context));
    }

    static String resolvePackage(Context context,
                                 OfficialBrandPolicy.Brand userMode,
                                 OfficialBrandPolicy.Brand vehicleBrand) {
        return OfficialBrandPolicy.packageForBrand(resolveBrand(context, userMode, vehicleBrand));
    }

    static String resolveConfiguredPackage(Context context) {
        if (context == null) return OfficialBrandPolicy.PKG_CONSUMER;
        VehicleIdentityStore store = new VehicleIdentityStore(context);
        VehicleGarage garage = store.loadGarage();
        VehicleProfile active = garage.findById(garage.pinnedProfileId);
        if (active == null && !garage.activeProfiles().isEmpty()) {
            active = garage.activeProfiles().get(0);
        }
        OfficialBrandPolicy.Brand vehicleBrand = active != null
                ? active.brand : OfficialBrandPolicy.Brand.AUTO;
        return resolvePackage(context, garage.brandMode, vehicleBrand);
    }

    /** 小组件备用仅支持吉利汽车与银河 App；AUTO 模式下若当前主包不支持，优先回退到已安装的吉利汽车或银河。 */
    static String resolveWidgetPackage(Context context) {
        String configured = resolveConfiguredPackage(context);
        if (OfficialBrandPolicy.supportsWidgetFallback(configured)) return configured;
        if (context != null) {
            VehicleGarage garage = new VehicleIdentityStore(context).loadGarage();
            if (garage.brandMode == OfficialBrandPolicy.Brand.AUTO) {
                if (isConsumerInstalled(context)) return OfficialBrandPolicy.PKG_CONSUMER;
                if (isGalaxyInstalled(context)) return OfficialBrandPolicy.PKG_GALAXY;
            }
        }
        return configured;
    }

    static String displayName(Context context, OfficialBrandPolicy.Brand userMode,
                              OfficialBrandPolicy.Brand vehicleBrand) {
        if (!isAnyInstalled(context)) {
            if (vehicleBrand != null && vehicleBrand != OfficialBrandPolicy.Brand.AUTO) {
                return OfficialBrandPolicy.displayNameForBrand(vehicleBrand);
            }
            if (userMode != null && userMode != OfficialBrandPolicy.Brand.AUTO) {
                return OfficialBrandPolicy.displayNameForBrand(userMode);
            }
            return "官方 App（吉利 / 银河 / 领克 / 几何）";
        }
        return OfficialBrandPolicy.displayNameForBrand(resolveBrand(context, userMode, vehicleBrand));
    }

    static String installedSummary(Context context) {
        boolean consumer = isConsumerInstalled(context);
        boolean galaxy = isGalaxyInstalled(context);
        boolean lynkco = isLynkcoInstalled(context);
        boolean geometry = isGeometryInstalled(context);
        return "吉利汽车：" + (consumer ? "已安装" : "未安装")
                + " · 银河：" + (galaxy ? "已安装" : "未安装")
                + " · 领克：" + (lynkco ? "已安装" : "未安装")
                + " · 几何：" + (geometry ? "已安装" : "未安装");
    }
}
