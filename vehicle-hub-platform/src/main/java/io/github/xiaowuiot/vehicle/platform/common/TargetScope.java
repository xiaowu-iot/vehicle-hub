package io.github.xiaowuiot.vehicle.platform.common;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

import java.util.Set;

/**
 * 规则、围栏、通知策略的生效范围（编译后）：命中车辆，或车辆所属组织在覆盖范围内（已展开下级组织）。
 *
 * @param vehicleIds 指定车辆
 * @param orgIds     覆盖的组织（含全部下级）
 */
public record TargetScope(Set<Long> vehicleIds, Set<Long> orgIds) {

    public TargetScope {
        vehicleIds = vehicleIds == null ? Set.of() : Set.copyOf(vehicleIds);
        orgIds = orgIds == null ? Set.of() : Set.copyOf(orgIds);
    }

    public boolean covers(Long vehicleId, Long orgId) {
        return vehicleId != null && vehicleIds.contains(vehicleId) || orgId != null && orgIds.contains(orgId);
    }

    public boolean covers(DeviceRef device) {
        return covers(device.vehicleId(), device.orgId());
    }
}
