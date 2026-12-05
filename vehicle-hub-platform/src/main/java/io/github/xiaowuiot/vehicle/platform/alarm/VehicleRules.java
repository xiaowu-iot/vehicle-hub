package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.platform.fence.CompiledFence;
import io.github.xiaowuiot.vehicle.platform.fence.FenceIndex;

import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一辆车生效的规则（按车辆 + 组织缓存，规则簿版本变化时整体作废）。
 *
 * @param bindings 规则和它在这辆车上实际用到的围栏
 * @param fences   这辆车相关的全部围栏
 * @param index    全局围栏空间索引
 */
public record VehicleRules(long version, List<Binding> bindings, Map<Long, CompiledFence> fences, FenceIndex index) {

    public static final VehicleRules NONE = new VehicleRules(0, List.of(), Map.of(), FenceIndex.empty());

    /** @param fenceIds 围栏规则在这辆车上用到的围栏（规则指定的 ∩ 绑定到这辆车的），非围栏规则为空 */
    public record Binding(CompiledRule rule, Set<Long> fenceIds) {
    }

    public boolean isEmpty() {
        return bindings.isEmpty();
    }

    /** 车辆当前在哪些生效中的相关围栏里：空间索引预筛 → 外包矩形 → 精确几何。 */
    public Set<Long> inside(GeoPoint p, Instant at, ZoneId zone) {
        if (fences.isEmpty()) {
            return Set.of();
        }
        Set<Long> in = new HashSet<>();
        for (CompiledFence f : index.candidates(p)) {
            if (fences.containsKey(f.id()) && f.active(at, zone) && f.geometry().contains(p)) {
                in.add(f.id());
            }
        }
        return in;
    }
}
