package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;

import java.time.Instant;
import java.time.ZoneId;

/**
 * 编译后的围栏：几何、外包矩形、时间段、绑定范围都已就绪，判断时不再碰数据库和 JSON。
 *
 * @param scope    绑定的车辆 / 组织；为空表示不限车辆（由引用它的报警规则决定范围）
 * @param maxSpeed 区域限速 km/h，0 表示不限
 */
public record CompiledFence(long id, String name, FenceShape shape, FenceGeometry geometry, BoundingBox bounds,
                            Schedule schedule, TargetScope scope, boolean unbound, int maxSpeed) {

    public CompiledFence(long id, String name, FenceShape shape, FenceGeometry geometry, Schedule schedule,
                         TargetScope scope, int maxSpeed) {
        this(id, name, shape, geometry, geometry.bounds(), schedule, scope,
                scope.vehicleIds().isEmpty() && scope.orgIds().isEmpty(), maxSpeed);
    }

    public boolean active(Instant at, ZoneId zone) {
        return schedule.active(at, zone);
    }

    public boolean appliesTo(Long vehicleId, Long orgId) {
        return unbound || scope.covers(vehicleId, orgId);
    }
}
