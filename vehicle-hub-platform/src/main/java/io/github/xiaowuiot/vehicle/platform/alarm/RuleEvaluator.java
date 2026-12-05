package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;
import io.github.xiaowuiot.vehicle.platform.fence.CompiledFence;
import io.github.xiaowuiot.vehicle.platform.fence.FenceGeometry;
import io.github.xiaowuiot.vehicle.platform.fence.FenceShape;
import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;

import java.util.function.Supplier;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 平台规则判断（纯逻辑，不碰 IO）：一个位置点 + 车辆状态机里的记忆 → 各报警键的投票。
 * 持续时长都按定位时间算，补传、乱序点在上游已经过滤。
 */
final class RuleEvaluator {

    private final double hysteresis;
    private final ZoneId zone;

    RuleEvaluator(double hysteresis, ZoneId zone) {
        this.hysteresis = hysteresis;
        this.zone = zone;
    }

    /**
     * @param vehicleLimit 车辆自己的限速，没有为空
     */
    Map<String, Vote> evaluate(VehicleRules rules, VehicleAlarmState s, Position p, Instant t, Integer vehicleLimit) {
        Map<String, Vote> votes = new HashMap<>();
        Set<Long> evaluated = new HashSet<>();
        Set<Long> inside = null;
        for (VehicleRules.Binding b : rules.bindings()) {
            CompiledRule r = b.rule();
            if (!r.schedule().active(t, zone)) {
                // 时段外不判断，记忆清掉：时段开始后重新计时、重新建立围栏基准
                continue;
            }
            evaluated.add(r.id());
            if (inside == null && r.params().usesFences()) {
                inside = rules.inside(p.point(), t, zone);
            }
            Ctx c = new Ctx(votes, s, r, b, rules, p, t, inside);
            switch (r.params()) {
                case RuleParams.Overspeed o -> overspeed(c, o, vehicleLimit);
                case RuleParams.Fatigue f -> fatigue(c, f);
                case RuleParams.ParkingTimeout pt -> parking(c, pt);
                case RuleParams.OfflineTimeout ignored -> {
                    // 离线没有位置可判断，由引擎的定时检查处理
                }
                case RuleParams.FenceInOut io -> fenceInOut(c, io);
                case RuleParams.FenceOverspeed fo -> fenceOverspeed(c, fo);
                case RuleParams.FenceStay fs -> fenceStay(c, fs);
                case RuleParams.RouteDeviation rd -> routeDeviation(c, rd);
            }
        }
        s.memory.keySet().retainAll(evaluated);
        return votes;
    }

    /** 一次判断的上下文，免得每个方法带一长串参数。 */
    private record Ctx(Map<String, Vote> votes, VehicleAlarmState s, CompiledRule rule, VehicleRules.Binding binding,
                       VehicleRules rules, Position p, Instant t, Set<Long> inside) {

        void raise(String key, AlarmType type, Long fenceId, String detail) {
            votes.merge(key, new Vote.Raise(type, rule.levelOr(type.level()), detail, rule.id(), fenceId), Vote::merge);
        }

        void holdIfOpen(String key) {
            if (s.isOpen(key)) {
                votes.merge(key, Vote.HOLD, Vote::merge);
            }
        }

        <T extends RuleMemory> T memory(Class<T> type, Supplier<T> factory) {
            return s.memory(rule.id(), type, factory);
        }

        /** 这条规则用到的围栏里，车辆当前在的。 */
        Set<Long> insideOfRule() {
            return inside.stream().filter(binding.fenceIds()::contains).collect(Collectors.toSet());
        }

        CompiledFence fence(long id) {
            return rules.fences().get(id);
        }
    }

    private void overspeed(Ctx c, RuleParams.Overspeed o, Integer vehicleLimit) {
        int limit = o.useVehicleLimit() && vehicleLimit != null && vehicleLimit > 0 ? vehicleLimit : o.speedLimit();
        String key = AlarmKeys.platform(AlarmCatalog.PLATFORM_OVERSPEED);
        RuleMemory.Since m = c.memory(RuleMemory.Since.class, RuleMemory.Since::new);
        double v = c.p().speed();
        if (v > limit) {
            if (m.at == null) {
                m.at = c.t();
            }
            if (seconds(m.at, c.t()) >= o.durationSeconds()) {
                c.raise(key, AlarmCatalog.PLATFORM_OVERSPEED, null,
                        Messages.get("platform.alarm.detail.overspeed", String.valueOf(limit), "%.1f".formatted(v)));
            } else {
                c.holdIfOpen(key);
            }
        } else {
            m.at = null;
            if (v > limit - hysteresis) {
                c.holdIfOpen(key);
            }
        }
    }

    private void fatigue(Ctx c, RuleParams.Fatigue f) {
        RuleMemory.Fatigue m = c.memory(RuleMemory.Fatigue.class, RuleMemory.Fatigue::new);
        Instant t = c.t();
        long minRest = f.minRestMinutes() * 60L;
        if (c.p().speed() >= f.movingSpeed()) {
            // 上报稀疏时，可能停了很久之后直接来一个行驶点：先看这次休息够不够
            if (m.drivingSince == null || m.restSince != null && seconds(m.restSince, t) >= minRest) {
                m.drivingSince = t;
            }
            m.restSince = null;
        } else if (m.drivingSince != null) {
            if (m.restSince == null) {
                m.restSince = t;
            }
            if (seconds(m.restSince, t) >= minRest) {
                // 休息够了，连续驾驶清零
                m.drivingSince = null;
                m.restSince = null;
            }
        }
        if (m.drivingSince != null) {
            long driving = seconds(m.drivingSince, m.restSince != null ? m.restSince : t);
            if (driving >= f.maxDrivingMinutes() * 60L) {
                c.raise(AlarmKeys.platform(AlarmCatalog.PLATFORM_FATIGUE), AlarmCatalog.PLATFORM_FATIGUE, null,
                        Messages.get("platform.alarm.detail.fatigue", String.valueOf(driving / 60), String.valueOf(f.maxDrivingMinutes())));
            }
        }
    }

    private void parking(Ctx c, RuleParams.ParkingTimeout pt) {
        RuleMemory.Since m = c.memory(RuleMemory.Since.class, RuleMemory.Since::new);
        boolean stopped = c.p().speed() < DeviceShadow.MOVING_SPEED && (!pt.accOnOnly() || c.p().accOn());
        if (!stopped) {
            m.at = null;
            return;
        }
        if (m.at == null) {
            m.at = c.t();
        }
        long minutes = seconds(m.at, c.t()) / 60;
        if (minutes >= pt.maxMinutes()) {
            c.raise(AlarmKeys.platform(AlarmCatalog.PLATFORM_PARKING_TIMEOUT), AlarmCatalog.PLATFORM_PARKING_TIMEOUT,
                    null, Messages.get("platform.alarm.detail.parking", String.valueOf(minutes), String.valueOf(pt.maxMinutes())));
        }
    }

    private void fenceInOut(Ctx c, RuleParams.FenceInOut io) {
        RuleMemory.Presence m = c.memory(RuleMemory.Presence.class, RuleMemory.Presence::new);
        Set<Long> now = c.insideOfRule();
        if (!m.initialized) {
            // 第一个点只建立基准：规则刚生效、平台刚重启时，车辆本来就在围栏里不算「驶入」
            m.inside = new HashSet<>(now);
            m.initialized = true;
        }
        Set<Long> candidates = new HashSet<>(now);
        candidates.addAll(m.inside);
        candidates.addAll(c.s().openFences(AlarmCatalog.PLATFORM_FENCE_ENTER));
        candidates.addAll(c.s().openFences(AlarmCatalog.PLATFORM_FENCE_EXIT));
        for (Long id : candidates) {
            CompiledFence f = c.fence(id);
            if (f == null || !c.binding().fenceIds().contains(id) || !f.active(c.t(), zone)) {
                // 围栏删了、解绑了、过了时段：不投票，开着的报警随之结束
                continue;
            }
            boolean in = now.contains(id);
            boolean was = m.inside.contains(id);
            if (io.alarmOnEnter()) {
                String key = AlarmKeys.fence(AlarmCatalog.PLATFORM_FENCE_ENTER, id);
                if (in && (!was || c.s().isOpen(key))) {
                    c.raise(key, AlarmCatalog.PLATFORM_FENCE_ENTER, id, Messages.get("platform.alarm.detail.fenceEnter", f.name()));
                }
            }
            if (io.alarmOnExit()) {
                String key = AlarmKeys.fence(AlarmCatalog.PLATFORM_FENCE_EXIT, id);
                if (!in && (was || c.s().isOpen(key))) {
                    c.raise(key, AlarmCatalog.PLATFORM_FENCE_EXIT, id, Messages.get("platform.alarm.detail.fenceExit", f.name()));
                }
            }
        }
        m.inside = new HashSet<>(now);
    }

    private void fenceOverspeed(Ctx c, RuleParams.FenceOverspeed fo) {
        RuleMemory.FenceTimers m = c.memory(RuleMemory.FenceTimers.class, RuleMemory.FenceTimers::new);
        Set<Long> now = c.insideOfRule();
        m.since.keySet().retainAll(now);
        double v = c.p().speed();
        for (Long id : now) {
            CompiledFence f = c.fence(id);
            int limit = fo.speedLimit() != null ? fo.speedLimit() : f.maxSpeed();
            if (limit <= 0) {
                continue;
            }
            String key = AlarmKeys.fence(AlarmCatalog.PLATFORM_FENCE_OVERSPEED, id);
            if (v > limit) {
                Instant since = m.since.computeIfAbsent(id, k -> c.t());
                if (seconds(since, c.t()) >= fo.durationSeconds()) {
                    c.raise(key, AlarmCatalog.PLATFORM_FENCE_OVERSPEED, id,
                            Messages.get("platform.alarm.detail.fenceOverspeed", f.name(), String.valueOf(limit), "%.1f".formatted(v)));
                } else {
                    c.holdIfOpen(key);
                }
            } else {
                m.since.remove(id);
                if (v > limit - hysteresis) {
                    c.holdIfOpen(key);
                }
            }
        }
    }

    private void fenceStay(Ctx c, RuleParams.FenceStay fs) {
        RuleMemory.FenceTimers m = c.memory(RuleMemory.FenceTimers.class, RuleMemory.FenceTimers::new);
        Set<Long> now = c.insideOfRule();
        m.since.keySet().retainAll(now);
        for (Long id : now) {
            long minutes = seconds(m.since.computeIfAbsent(id, k -> c.t()), c.t()) / 60;
            if (minutes >= fs.maxMinutes()) {
                c.raise(AlarmKeys.fence(AlarmCatalog.PLATFORM_FENCE_STAY, id), AlarmCatalog.PLATFORM_FENCE_STAY, id,
                        Messages.get("platform.alarm.detail.fenceStay", c.fence(id).name(), String.valueOf(minutes), String.valueOf(fs.maxMinutes())));
            }
        }
    }

    private void routeDeviation(Ctx c, RuleParams.RouteDeviation rd) {
        List<CompiledFence> routes = c.binding().fenceIds().stream().map(c::fence).filter(Objects::nonNull)
                .filter(f -> f.shape() == FenceShape.ROUTE && f.active(c.t(), zone)).toList();
        RuleMemory.Since m = c.memory(RuleMemory.Since.class, RuleMemory.Since::new);
        if (routes.isEmpty()) {
            m.at = null;
            return;
        }
        if (routes.stream().anyMatch(f -> c.inside().contains(f.id()))) {
            m.at = null;
            return;
        }
        if (m.at == null) {
            m.at = c.t();
        }
        if (seconds(m.at, c.t()) >= rd.durationSeconds()) {
            CompiledFence nearest = routes.getFirst();
            double best = Double.MAX_VALUE;
            for (CompiledFence f : routes) {
                double d = ((FenceGeometry.Route) f.geometry()).distance(c.p().point());
                if (d < best) {
                    best = d;
                    nearest = f;
                }
            }
            c.raise(AlarmKeys.platform(AlarmCatalog.PLATFORM_ROUTE_DEVIATION), AlarmCatalog.PLATFORM_ROUTE_DEVIATION,
                    nearest.id(), Messages.get("platform.alarm.detail.routeDeviation", nearest.name(), "%.0f".formatted(best)));
        }
    }

    private static long seconds(Instant from, Instant to) {
        return Duration.between(from, to).toSeconds();
    }
}
