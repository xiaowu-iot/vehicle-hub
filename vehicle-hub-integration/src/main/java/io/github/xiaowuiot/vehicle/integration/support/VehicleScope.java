package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 车辆范围：推送订阅、808 转发、809 链路都用它决定「哪些车的数据往外送」。
 *
 * @param type                范围类型
 * @param ids                 ORG 时是组织 ID，VEHICLE 时是车辆 ID
 * @param includeUnregistered ALL 时是否包含未建档的终端（其他类型的范围本来就要求建档）
 */
public record VehicleScope(Type type, Set<Long> ids, boolean includeUnregistered) {

    public enum Type {
        /** 全部车辆 */
        ALL,
        /** 指定组织（只匹配档案上直接挂的组织，不含下级组织，见模块报告里的 core 修改建议） */
        ORG,
        /** 指定车辆 */
        VEHICLE
    }

    public VehicleScope {
        Objects.requireNonNull(type, "type");
        ids = ids == null ? Set.of() : Set.copyOf(ids);
        if (type != Type.ALL && ids.isEmpty()) {
            throw new IllegalArgumentException(Messages.get("scope.selectOne"));
        }
    }

    public static VehicleScope all(boolean includeUnregistered) {
        return new VehicleScope(Type.ALL, Set.of(), includeUnregistered);
    }

    public boolean matches(DeviceRef device) {
        return switch (type) {
            case ALL -> device.registered() || includeUnregistered;
            case ORG -> device.orgId() != null && ids.contains(device.orgId());
            case VEHICLE -> device.vehicleId() != null && ids.contains(device.vehicleId());
        };
    }

    // ---------------- 存库：类型 + 逗号分隔的 ID ----------------

    public String idsText() {
        return ids.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
    }

    public static VehicleScope of(String type, String ids, boolean includeUnregistered) {
        Set<Long> set = ids == null || ids.isBlank() ? Set.of()
                : Arrays.stream(ids.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Long::valueOf)
                .collect(Collectors.toUnmodifiableSet());
        return new VehicleScope(Type.valueOf(type), set, includeUnregistered);
    }
}
