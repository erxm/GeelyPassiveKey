package com.luca.geelykeyradar;

import java.util.Arrays;
import java.util.Collections;

/** 多车车库扫描合并、跨品牌车辆匹配隔离与单车锁定纯 Java 回归。 */
public final class VehicleGarageTest {
    public static void main(String[] args) {
        multiCarScanPlanCombinesNarrowFiltersWithoutBroadLeak();
        multiCarMatcherRoutesToCorrectBrandProfile();
        pinnedCarExcludesOtherCars();
        explicitLearningProfileUsesLearningScan();
        duplicateUnaliasedProfilesMergeAndPreserveAliasAndPin();
        fourBrandGarageRoutesLynkcoAndGeometry();
        System.out.println("VehicleGarageTest passed");
    }

    private static VehicleProfile consumerCar() {
        VehicleIdentity id = VehicleIdentity.from(
                beacon("AA:00:00:00:00:01", "GeelyVehicle819", "19"));
        return new VehicleProfile("car-consumer", "星越L", OfficialBrandPolicy.Brand.CONSUMER,
                "星越L", id, VehicleLearningState.CONNECTED, true);
    }

    private static VehicleProfile galaxyCar() {
        VehicleIdentity id = VehicleIdentity.from(
                beacon("AA:00:00:00:00:02", "GeelyVehicle245", "45"));
        return new VehicleProfile("car-galaxy", "银河E5", OfficialBrandPolicy.Brand.GALAXY,
                "银河E5", id, VehicleLearningState.CONNECTED, true);
    }

    private static void multiCarScanPlanCombinesNarrowFiltersWithoutBroadLeak() {
        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(consumerCar(), galaxyCar()), "", "", OfficialBrandPolicy.Brand.AUTO);
        check(garage.isMultiCarAutoMode(), "两台车均启用且未锁定时应处于多车自动模式");
        VehicleScanPolicy.Plan plan = garage.buildScanPlan();
        check("MULTI_TRACKING".equals(plan.mode), "双车合并计划应使用 MULTI_TRACKING");
        check(plan.matches(beacon("AA:00:00:00:00:01", "GeelyVehicle819", "19")), "应匹配吉利星越L");
        check(plan.matches(beacon("AA:00:00:00:00:02", "GeelyVehicle245", "45")), "应匹配银河E5");
        check(!plan.matches(beacon("BB:00:00:00:00:99", "GeelyVehicle999", "99")),
                "多车合并也不得退化成裸宽过滤放行陌生车辆");
        for (VehicleScanPolicy.Rule rule : plan.rules) {
            check(rule.kind != VehicleScanPolicy.Kind.SERVICE, "多车追踪计划不能保留裸 FDFD 宽规则");
        }
    }

    private static void multiCarMatcherRoutesToCorrectBrandProfile() {
        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(consumerCar(), galaxyCar()), "", "", OfficialBrandPolicy.Brand.AUTO);
        VehicleGarage.MatchResult m1 = garage.matchBest(
                beacon("CC:00:00:00:00:11", "GeelyVehicle819", "19"));
        check(m1 != null && "car-consumer".equals(m1.profile.id)
                && m1.profile.brand == OfficialBrandPolicy.Brand.CONSUMER
                && m1.match == VehicleIdentity.Match.NAME,
                "819 轮换 MAC 后仍必须精准路由到吉利汽车星越L档案");

        VehicleGarage.MatchResult m2 = garage.matchBest(
                beacon("AA:00:00:00:00:02", "", "45"));
        check(m2 != null && "car-galaxy".equals(m2.profile.id)
                && m2.profile.brand == OfficialBrandPolicy.Brand.GALAXY
                && m2.match == VehicleIdentity.Match.ADDRESS,
                "地址匹配必须路由到银河E5档案");

        check(garage.matchBest(beacon("DD:00:00:00:00:77", "GeelyVehicle777", "77")) == null,
                "非车库车辆必须被拒绝");
    }

    private static void pinnedCarExcludesOtherCars() {
        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(consumerCar(), galaxyCar()), "car-galaxy", "",
                OfficialBrandPolicy.Brand.AUTO);
        check(!garage.isMultiCarAutoMode(), "锁定单车时不处于多车模式");
        check(garage.matchBest(beacon("AA:00:00:00:00:01", "GeelyVehicle819", "19")) == null,
                "锁定银河E5时必须忽略星越L广播");
        check(garage.matchBest(beacon("AA:00:00:00:00:02", "GeelyVehicle245", "45")) != null,
                "锁定银河E5时只匹配银河E5");
    }

    private static void explicitLearningProfileUsesLearningScan() {
        VehicleProfile unlearned = new VehicleProfile("car-new", "新星越L",
                OfficialBrandPolicy.Brand.CONSUMER, "星越L", null, VehicleLearningState.UNKNOWN, true);
        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(galaxyCar(), unlearned), "", "car-new", OfficialBrandPolicy.Brand.AUTO);
        check(garage.isExplicitLearning(), "显式学习无线索新车时应识别为学习模式");
        check("LEARNING".equals(garage.buildScanPlan().mode), "学习无线索新车时应使用 LEARNING 扫描计划");
    }

    private static void duplicateUnaliasedProfilesMergeAndPreserveAliasAndPin() {
        VehicleIdentity oldId = VehicleIdentity.from(
                beacon("AA:00:00:00:00:01", "GeelyVehicle245", "45"));
        VehicleIdentity newId = new VehicleIdentity("BB:00:00:00:00:09", "GeelyVehicle245",
                "45", "245", "060200143435", VehicleBeacon.COMPANY_ID_GEELY,
                oldId.learnedAtMs + 5000L);
        VehicleProfile aliasedOld = new VehicleProfile("car-1", "主力银河E5",
                OfficialBrandPolicy.Brand.GALAXY, "银河E5", oldId,
                VehicleLearningState.CONNECTED, true);
        VehicleProfile autoDup = new VehicleProfile("car-auto-2", "",
                OfficialBrandPolicy.Brand.GALAXY, "", newId,
                VehicleLearningState.CONNECTED, true);
        VehicleProfile starwishA = new VehicleProfile("car-sw1", "星愿一号",
                OfficialBrandPolicy.Brand.GALAXY, "星愿",
                VehicleIdentity.from(VehicleBeacon.parse("CC:00:00:00:00:11", "GeelyAuto", -70, 1000, null, null, null, true)),
                VehicleLearningState.CONNECTED, true);
        VehicleProfile starwishB = new VehicleProfile("car-sw2", "星愿二号",
                OfficialBrandPolicy.Brand.GALAXY, "星愿",
                VehicleIdentity.from(VehicleBeacon.parse("CC:00:00:00:00:22", "GeelyAuto", -70, 1000, null, null, null, true)),
                VehicleLearningState.CONNECTED, true);

        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(aliasedOld, autoDup, starwishA, starwishB),
                "car-auto-2", "", OfficialBrandPolicy.Brand.AUTO);
        VehicleGarage deduped = garage.deduplicateMergedProfiles();
        check(deduped.profiles.size() == 3, "同车未命名重复档案必须合并为1个，同时保留两台不同星愿");
        VehicleProfile mergedE5 = deduped.findById("car-1");
        check(mergedE5 != null && "主力银河E5".equals(mergedE5.alias)
                && "BB:00:00:00:00:09".equals(mergedE5.identity.address),
                "合并后应保留用户别名并采用最新已学地址");
        check("car-1".equals(deduped.pinnedProfileId), "锁定状态应随合并迁移到保留档案");
    }


    private static void fourBrandGarageRoutesLynkcoAndGeometry() {
        VehicleProfile lynk = new VehicleProfile("car-lynk", "领克08", OfficialBrandPolicy.Brand.LYNKCO,
                "领克08", VehicleIdentity.from(beacon("AA:00:00:00:00:03", "GeelyVehicle608", "08")),
                VehicleLearningState.CONNECTED, true);
        VehicleProfile geo = new VehicleProfile("car-geo", "几何E", OfficialBrandPolicy.Brand.GEOMETRY,
                "几何E", VehicleIdentity.from(beacon("AA:00:00:00:00:04", "GeelyVehicle719", "19")),
                VehicleLearningState.CONNECTED, true);
        VehicleGarage garage = new VehicleGarage(
                Arrays.asList(consumerCar(), galaxyCar(), lynk, geo),
                "", "", OfficialBrandPolicy.Brand.AUTO);
        check(garage.isMultiCarAutoMode() && garage.enabledCount() == 4, "四品牌四车均应参与多车自动模式");
        VehicleGarage.MatchResult mLynk = garage.matchBest(
                beacon("CC:00:00:00:00:33", "GeelyVehicle608", "08"));
        VehicleGarage.MatchResult mGeo = garage.matchBest(
                beacon("AA:00:00:00:00:04", "", "19"));
        check(mLynk != null && "car-lynk".equals(mLynk.profile.id)
                        && mLynk.profile.brand == OfficialBrandPolicy.Brand.LYNKCO,
                "608 应精确路由到领克08档案");
        check(mGeo != null && "car-geo".equals(mGeo.profile.id)
                        && mGeo.profile.brand == OfficialBrandPolicy.Brand.GEOMETRY,
                "地址匹配应精确路由到几何E档案");
    }

    private static VehicleBeacon beacon(String address, String name, String tail) {
        byte[] payload = new byte[]{6, 2, 0, 20, (byte) tail.charAt(0), (byte) tail.charAt(1)};
        return VehicleBeacon.parse(address, name, -70, 1000, payload, null, null, false);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
