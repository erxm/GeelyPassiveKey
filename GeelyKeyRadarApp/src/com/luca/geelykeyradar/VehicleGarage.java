package com.luca.geelykeyradar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 多车无感车库协调器（纯 Java）：
 * - 支持“多车自动无感”（同时扫描并匹配全部启用车辆）或“锁定单车”；
 * - 显式支持对某台待学习新车进入学习模式；
 * - 匹配时严格按 ADDRESS > NAME > HINT 优先级，并拒绝 CONFLICT。
 */
final class VehicleGarage {
    static final class MatchResult {
        final VehicleProfile profile;
        final VehicleIdentity.Match match;

        MatchResult(VehicleProfile profile, VehicleIdentity.Match match) {
            this.profile = profile;
            this.match = match;
        }
    }

    final List<VehicleProfile> profiles;
    final String pinnedProfileId;
    final String learningProfileId;
    final OfficialBrandPolicy.Brand brandMode;

    VehicleGarage(List<VehicleProfile> profiles, String pinnedProfileId,
                  String learningProfileId, OfficialBrandPolicy.Brand brandMode) {
        this.profiles = profiles == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(profiles));
        this.pinnedProfileId = pinnedProfileId == null ? "" : pinnedProfileId.trim();
        this.learningProfileId = learningProfileId == null ? "" : learningProfileId.trim();
        this.brandMode = brandMode == null ? OfficialBrandPolicy.Brand.AUTO : brandMode;
    }

    static VehicleGarage empty(OfficialBrandPolicy.Brand brandMode) {
        return new VehicleGarage(Collections.emptyList(), "", "", brandMode);
    }

    VehicleProfile findById(String id) {
        if (id == null || id.trim().isEmpty()) return null;
        for (VehicleProfile profile : profiles) {
            if (id.equals(profile.id)) return profile;
        }
        return null;
    }

    /** 返回当前参与扫描与匹配的车辆列表。锁定单车时仅包含该车；否则包含所有已启用车辆。 */
    List<VehicleProfile> activeProfiles() {
        VehicleProfile learning = findById(learningProfileId);
        if (learning != null) {
            return Collections.singletonList(learning);
        }
        VehicleProfile pinned = findById(pinnedProfileId);
        if (pinned != null) {
            return Collections.singletonList(pinned);
        }
        List<VehicleProfile> enabled = new ArrayList<>();
        for (VehicleProfile profile : profiles) {
            if (profile.enabled) enabled.add(profile);
        }
        return enabled;
    }

    int enabledCount() {
        int count = 0;
        for (VehicleProfile profile : profiles) {
            if (profile.enabled) count++;
        }
        return count;
    }

    boolean isMultiCarAutoMode() {
        return pinnedProfileId.isEmpty() && learningProfileId.isEmpty() && enabledCount() >= 2;
    }

    boolean isExplicitLearning() {
        VehicleProfile learning = findById(learningProfileId);
        return learning != null && !learning.hasMatchableClue();
    }

    /** 根据当前启用车辆生成硬件 BLE ScanFilter 计划；若待学习新车尚无线索则返回 LEARNING 宽过滤。 */
    VehicleScanPolicy.Plan buildScanPlan() {
        VehicleProfile learning = findById(learningProfileId);
        if (learning != null) {
            return learning.hasMatchableClue()
                    ? VehicleScanPolicy.build(learning.identity)
                    : VehicleScanPolicy.build(null);
        }
        List<VehicleProfile> active = activeProfiles();
        if (active.isEmpty()) return VehicleScanPolicy.build(null);
        List<VehicleIdentity> identities = new ArrayList<>();
        for (VehicleProfile profile : active) {
            if (profile.hasMatchableClue()) {
                identities.add(profile.identity);
            }
        }
        if (identities.isEmpty()) {
            return VehicleScanPolicy.build(null);
        }
        return VehicleScanPolicy.buildMulti(identities);
    }

    /**
     * 在全部参与车辆中选择最匹配当前广播的档案。
     * 优先级：已学习 ADDRESS > 完整 NAME > 稳定 HINT；任何冲突车名直接排除。
     */
    MatchResult matchBest(VehicleBeacon ad) {
        if (ad == null) return null;
        MatchResult best = null;
        int bestRank = -1;
        for (VehicleProfile profile : activeProfiles()) {
            if (profile.identity == null) continue;
            VehicleIdentity.Match m = profile.identity.match(ad);
            int rank = rank(m);
            if (rank > bestRank) {
                bestRank = rank;
                best = new MatchResult(profile, m);
            }
        }
        return best;
    }

    static boolean isBrandCompatible(OfficialBrandPolicy.Brand a, OfficialBrandPolicy.Brand b) {
        return a == null || b == null
                || a == OfficialBrandPolicy.Brand.AUTO
                || b == OfficialBrandPolicy.Brand.AUTO
                || a == b;
    }

    static boolean sameVehicleIdentity(VehicleProfile a, VehicleProfile b) {
        if (a == null || b == null || a.identity == null || b.identity == null) return false;
        if (!isBrandCompatible(a.brand, b.brand)) return false;
        if (a.identity.conflicts(b.identity.name, b.identity.vinTail2, b.identity.vinTail3)) return false;
        if (a.hasLearnedAddress() && b.hasLearnedAddress()
                && a.identity.address.equalsIgnoreCase(b.identity.address)) {
            return true;
        }
        if (VehicleBeacon.isGeelyVehicleName(a.identity.name)
                && a.identity.name.equalsIgnoreCase(b.identity.name)) {
            return true;
        }
        return !a.identity.vinTail3.isEmpty()
                && a.identity.vinTail3.equalsIgnoreCase(b.identity.vinTail3);
    }

    /** 查找同一辆车（同已学 MAC 或同 GeelyVehicleXXX / 三位尾号），防止轮换连接后重复建档。 */
    VehicleProfile findDuplicateProfile(VehicleIdentity candidate, OfficialBrandPolicy.Brand brand) {
        if (candidate == null) return null;
        VehicleProfile probe = new VehicleProfile("", "", brand, "", candidate, "", true);
        VehicleProfile fallback = null;
        for (VehicleProfile existing : profiles) {
            if (!sameVehicleIdentity(existing, probe)) continue;
            if (!existing.alias.isEmpty() || existing.id.equals(pinnedProfileId)) return existing;
            if (fallback == null) fallback = existing;
        }
        return fallback;
    }

    /** 合并同一辆车产生的未命名重复档案，保留用户别名、锁定状态与最新已学地址。 */
    VehicleGarage deduplicateMergedProfiles() {
        if (profiles.size() <= 1) return this;
        List<VehicleProfile> kept = new ArrayList<>();
        String nextPinned = pinnedProfileId;
        String nextLearning = learningProfileId;
        boolean changed = false;
        for (VehicleProfile current : profiles) {
            int matchIndex = -1;
            for (int i = 0; i < kept.size(); i++) {
                VehicleProfile existing = kept.get(i);
                boolean aliasCompatible = existing.alias.isEmpty()
                        || current.alias.isEmpty()
                        || existing.alias.equalsIgnoreCase(current.alias);
                if (aliasCompatible && sameVehicleIdentity(existing, current)) {
                    matchIndex = i;
                    break;
                }
            }
            if (matchIndex < 0) {
                kept.add(current);
                continue;
            }
            changed = true;
            VehicleProfile existing = kept.get(matchIndex);
            boolean preferCurrentId = (!current.alias.isEmpty() && existing.alias.isEmpty())
                    || (current.alias.isEmpty() == existing.alias.isEmpty()
                    && current.id.equals(nextPinned) && !existing.id.equals(nextPinned));
            VehicleProfile primary = preferCurrentId ? current : existing;
            VehicleProfile secondary = preferCurrentId ? existing : current;
            String mergedAlias = !primary.alias.isEmpty() ? primary.alias : secondary.alias;
            String mergedModel = !primary.modelHint.isEmpty() ? primary.modelHint : secondary.modelHint;
            OfficialBrandPolicy.Brand mergedBrand = primary.brand != OfficialBrandPolicy.Brand.AUTO
                    ? primary.brand : secondary.brand;
            VehicleIdentity mergedId = primary.identity;
            String mergedSource = primary.learningSource;
            if (secondary.hasLearnedAddress() && (!primary.hasLearnedAddress()
                    || (secondary.identity.learnedAtMs > primary.identity.learnedAtMs))) {
                mergedId = secondary.identity;
                mergedSource = secondary.learningSource;
            }
            boolean mergedEnabled = primary.enabled || secondary.enabled;
            VehicleProfile merged = new VehicleProfile(primary.id, mergedAlias, mergedBrand,
                    mergedModel, mergedId, mergedSource, mergedEnabled);
            kept.set(matchIndex, merged);
            if (secondary.id.equals(nextPinned)) nextPinned = primary.id;
            if (secondary.id.equals(nextLearning)) nextLearning = primary.id;
        }
        return changed ? new VehicleGarage(kept, nextPinned, nextLearning, brandMode) : this;
    }

    private static int rank(VehicleIdentity.Match match) {
        if (match == VehicleIdentity.Match.ADDRESS) return 3;
        if (match == VehicleIdentity.Match.NAME) return 2;
        if (match == VehicleIdentity.Match.HINT) return 1;
        return -1;
    }
}
