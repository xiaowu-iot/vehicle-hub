package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;
import io.github.xiaowuiot.vehicle.platform.fence.CompiledFence;
import io.github.xiaowuiot.vehicle.platform.fence.FenceGeometry;
import io.github.xiaowuiot.vehicle.platform.fence.FenceIndex;
import io.github.xiaowuiot.vehicle.platform.fence.FenceShape;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 报警状态机：终端报警位上升沿 / 下降沿、各平台规则、去重收敛、热更新、主动安全、新能源。
 */
class AlarmProcessorTest {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final Instant T0 = Instant.parse("2026-12-01T02:00:00Z");
    static final DeviceRef CAR = new DeviceRef("13800000001", 1L, 100L, "浙A12345", 2, null, 1L);

    /** 记录引擎输出的假 Sink。 */
    static final class Recorder implements AlarmProcessor.Sink {
        final List<OpenAlarm> raised = new ArrayList<>();
        final List<OpenAlarm> progressed = new ArrayList<>();
        final List<OpenAlarm> closed = new ArrayList<>();

        public void raised(OpenAlarm a) {
            raised.add(a);
        }

        public void progressed(OpenAlarm a) {
            progressed.add(a);
        }

        public void closed(OpenAlarm a) {
            closed.add(a);
        }

        List<String> raisedTypes() {
            return raised.stream().map(a -> a.getType().code()).toList();
        }

        List<String> closedTypes() {
            return closed.stream().map(a -> a.getType().code()).toList();
        }
    }

    Recorder sink;
    AtomicReference<VehicleRules> rules;
    Map<Long, Integer> limits;
    AlarmProcessor processor;

    @BeforeEach
    void setUp() {
        sink = new Recorder();
        rules = new AtomicReference<>(VehicleRules.NONE);
        limits = new HashMap<>();
        processor = new AlarmProcessor(d -> rules.get(), limits::get, d -> true, sink,
                new AlarmProcessor.Settings(3, Duration.ofSeconds(30), Duration.ofMinutes(10)), ZONE);
    }

    static Position pos(double lng, double lat, double speed, Instant t) {
        return pos(lng, lat, speed, t, 0);
    }

    static Position pos(double lng, double lat, double speed, Instant t, long alarmFlags) {
        return Position.builder().lng(lng).lat(lat).speed(speed).gpsTime(t).statusFlags(0b11).alarmFlags(alarmFlags)
                .build();
    }

    static Instant at(int seconds) {
        return T0.plusSeconds(seconds);
    }

    static CompiledRule rule(long id, RuleParams params) {
        return new CompiledRule(id, "规则" + id, 0, params, Schedule.ALWAYS, new TargetScope(Set.of(), Set.of(1L)));
    }

    static VehicleRules rules(List<CompiledFence> fences, CompiledRule... rs) {
        Map<Long, CompiledFence> fenceMap = new HashMap<>();
        fences.forEach(f -> fenceMap.put(f.id(), f));
        List<VehicleRules.Binding> bindings = new ArrayList<>();
        for (CompiledRule r : rs) {
            Set<Long> ids = r.params().usesFences() ? fenceMap.keySet().stream()
                    .filter(id -> r.params().referencedFences().isEmpty() || r.params().referencedFences().contains(id))
                    .filter(id -> !(r.params() instanceof RuleParams.RouteDeviation)
                            || fenceMap.get(id).shape() == FenceShape.ROUTE)
                    .collect(java.util.stream.Collectors.toSet()) : Set.of();
            bindings.add(new VehicleRules.Binding(r, ids));
        }
        return new VehicleRules(1, bindings, fenceMap, new FenceIndex(fences, 0.01, 4096));
    }

    static CompiledFence circle(long id, double lng, double lat, double radius) {
        return new CompiledFence(id, "圆" + id, FenceShape.CIRCLE, new FenceGeometry.Circle(GeoPoint.of(lng, lat), radius),
                Schedule.ALWAYS, new TargetScope(Set.of(), Set.of()), 0);
    }

    @Nested
    class TerminalBits {

        @Test
        void risingEdgeRaisesFallingEdgeCloses() {
            processor.onLocation(CAR, pos(120, 30, 10, at(0), 1L), at(0));
            processor.onLocation(CAR, pos(120, 30, 10, at(10), 1L | 1L << 7), at(10));
            processor.onLocation(CAR, pos(120, 30, 10, at(20), 1L << 7), at(20));
            processor.onLocation(CAR, pos(120, 30, 10, at(30), 0), at(30));

            assertThat(sink.raisedTypes()).containsExactly("TERMINAL_EMERGENCY", "TERMINAL_POWER_UNDERVOLTAGE");
            assertThat(sink.closedTypes()).containsExactly("TERMINAL_EMERGENCY", "TERMINAL_POWER_UNDERVOLTAGE");
            OpenAlarm emergency = sink.closed.getFirst();
            assertThat(emergency.getStartedAt()).isEqualTo(at(0));
            assertThat(emergency.getEndedAt()).isEqualTo(at(20));
            assertThat(emergency.getHits()).isEqualTo(2);
            assertThat(emergency.getLevel()).isEqualTo(AlarmCatalog.URGENT);
            AlarmInfo info = emergency.info();
            assertThat(info.source()).isEqualTo(AlarmInfo.Source.TERMINAL);
            assertThat(info.device()).isEqualTo(CAR);
            assertThat(info.closed()).isTrue();
        }

        @Test
        void sameBitHeldDoesNotDuplicateAndWritesProgressThrottled() {
            for (int s = 0; s <= 120; s += 5) {
                processor.onLocation(CAR, pos(120, 30, 50 + s / 10.0, at(s), 1L << 1), at(s));
            }
            assertThat(sink.raised).hasSize(1);
            assertThat(processor.open(CAR.terminalId())).hasSize(1);
            OpenAlarm a = processor.open(CAR.terminalId()).getFirst();
            assertThat(a.getHits()).isEqualTo(25);
            assertThat(a.getMaxSpeed()).isEqualTo(62.0);
            // 30 秒节流：120 秒内写了 4 次进度
            assertThat(sink.progressed).hasSize(4);
        }

        @Test
        void outOfOrderPointIsIgnored() {
            processor.onLocation(CAR, pos(120, 30, 10, at(10), 1L), at(10));
            processor.onLocation(CAR, pos(120, 30, 10, at(5), 0), at(11));
            assertThat(sink.closed).isEmpty();
        }

        @Test
        void offlineClosesEverything() {
            processor.onLocation(CAR, pos(120, 30, 10, at(0), 1L | 1L << 4), at(0));
            processor.onOffline(CAR, at(60));
            assertThat(sink.closed).hasSize(2).allMatch(a -> a.getEndedAt().equals(at(60)));
            assertThat(processor.open(CAR.terminalId())).isEmpty();
        }
    }

    @Nested
    class Overspeed {

        @Test
        void raisesOnlyAfterDurationAndClosesBelowHysteresis() {
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(80, false, 10))));
            processor.onLocation(CAR, pos(120, 30, 90, at(0)), at(0));
            processor.onLocation(CAR, pos(120, 30, 92, at(5)), at(5));
            assertThat(sink.raised).isEmpty();
            processor.onLocation(CAR, pos(120, 30, 95, at(10)), at(10));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_OVERSPEED");
            assertThat(sink.raised.getFirst().getStartedAt()).isEqualTo(at(10));
            // 回差区间（77~80）内保持
            processor.onLocation(CAR, pos(120, 30, 78, at(15)), at(15));
            assertThat(sink.closed).isEmpty();
            processor.onLocation(CAR, pos(120, 30, 70, at(20)), at(20));
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_OVERSPEED");
            assertThat(sink.closed.getFirst().getMaxSpeed()).isEqualTo(95.0);
        }

        @Test
        void shortSpikeDoesNotRaise() {
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(80, false, 10))));
            processor.onLocation(CAR, pos(120, 30, 90, at(0)), at(0));
            processor.onLocation(CAR, pos(120, 30, 60, at(5)), at(5));
            processor.onLocation(CAR, pos(120, 30, 90, at(8)), at(8));
            processor.onLocation(CAR, pos(120, 30, 60, at(12)), at(12));
            assertThat(sink.raised).isEmpty();
        }

        @Test
        void vehicleLimitTakesPrecedenceWhenAsked() {
            limits.put(100L, 60);
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(80, true, 0))));
            processor.onLocation(CAR, pos(120, 30, 70, at(0)), at(0));
            assertThat(sink.raised).singleElement().satisfies(a -> assertThat(a.getDetail()).contains("限速 60"));
        }

        @Test
        void twoRulesSameTypeDoNotFlap() {
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(80, false, 0)),
                    rule(2, new RuleParams.Overspeed(100, false, 0))));
            processor.onLocation(CAR, pos(120, 30, 90, at(0)), at(0));
            processor.onLocation(CAR, pos(120, 30, 95, at(5)), at(5));
            assertThat(sink.raised).hasSize(1);
            assertThat(sink.closed).isEmpty();
        }

        @Test
        void scheduleOutsideTimeWindowDoesNotAlarm() {
            // T0 是北京时间 10:00，规则只在 20:00~06:00 生效
            Schedule night = new Schedule(List.of(new Schedule.Slot(Set.of(), "20:00", "06:00")));
            rules.set(rules(List.of(), new CompiledRule(1, "夜间限速", 0, new RuleParams.Overspeed(60, false, 0), night,
                    new TargetScope(Set.of(), Set.of(1L)))));
            processor.onLocation(CAR, pos(120, 30, 90, at(0)), at(0));
            assertThat(sink.raised).isEmpty();
            Instant night23 = Instant.parse("2026-12-01T15:00:00Z");
            processor.onLocation(CAR, pos(120, 30, 90, night23), night23);
            assertThat(sink.raised).hasSize(1);
        }
    }

    @Nested
    class Fatigue {

        RuleParams.Fatigue fatigue = new RuleParams.Fatigue(240, 20, 5.0);

        @Test
        void continuousDrivingRaisesAndEnoughRestResets() {
            rules.set(rules(List.of(), rule(1, fatigue)));
            // 行驶 4 小时，中间停 10 分钟（不够 20 分钟，不清零）
            int t = 0;
            for (; t < 2 * 3600; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 60, at(t)), at(t));
            }
            for (int end = t + 600; t < end; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 0, at(t)), at(t));
            }
            for (int end = t + 2 * 3600; t <= end; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 60, at(t)), at(t));
            }
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_FATIGUE");
            // 停车休息 15 分钟：报警保持
            int restStart = t;
            for (int end = t + 900; t <= end; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 0, at(t)), at(t));
            }
            assertThat(sink.closed).isEmpty();
            // 休息满 20 分钟：清零、结束
            for (int end = restStart + 1300; t <= end; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 0, at(t)), at(t));
            }
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_FATIGUE");
            // 再开 1 小时，不会立刻又报
            for (int end = t + 3600; t <= end; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 60, at(t)), at(t));
            }
            assertThat(sink.raised).hasSize(1);
        }

        @Test
        void sparseReportsAfterLongStopStillReset() {
            rules.set(rules(List.of(), rule(1, fatigue)));
            processor.onLocation(CAR, pos(120, 30, 60, at(0)), at(0));
            processor.onLocation(CAR, pos(120, 30, 60, at(3 * 3600)), at(3 * 3600));
            processor.onLocation(CAR, pos(120, 30, 0, at(3 * 3600 + 60)), at(3 * 3600 + 60));
            // 停了 1 小时后直接来一个行驶点：应该从这里重新计时
            processor.onLocation(CAR, pos(120, 30, 60, at(4 * 3600 + 120)), at(4 * 3600 + 120));
            processor.onLocation(CAR, pos(120, 30, 60, at(5 * 3600)), at(5 * 3600));
            assertThat(sink.raised).isEmpty();
        }
    }

    @Nested
    class OfflineAndParking {

        @Test
        void offlineTimeoutRaisesOnceAndClosesWhenOnline() {
            rules.set(rules(List.of(), rule(1, new RuleParams.OfflineTimeout(30))));
            Position last = pos(120, 30, 0, at(0));
            processor.checkOffline(CAR, at(0), last, at(29 * 60));
            assertThat(sink.raised).isEmpty();
            processor.checkOffline(CAR, at(0), last, at(31 * 60));
            processor.checkOffline(CAR, at(0), last, at(40 * 60));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_OFFLINE_TIMEOUT");
            assertThat(sink.raised.getFirst().getStartedAt()).isEqualTo(at(30 * 60));
            processor.onOnline(CAR, at(45 * 60));
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_OFFLINE_TIMEOUT");
        }

        @Test
        void parkingTimeoutWithAccFilter() {
            rules.set(rules(List.of(), rule(1, new RuleParams.ParkingTimeout(10, true))));
            // ACC 关的停车不算
            for (int t = 0; t <= 20 * 60; t += 60) {
                processor.onLocation(CAR, Position.builder().lng(120).lat(30).speed(0).gpsTime(at(t))
                        .statusFlags(0b10).build(), at(t));
            }
            assertThat(sink.raised).isEmpty();
            for (int t = 21 * 60; t <= 40 * 60; t += 60) {
                processor.onLocation(CAR, pos(120, 30, 0, at(t)), at(t));
            }
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_PARKING_TIMEOUT");
            processor.onLocation(CAR, pos(120, 30, 30, at(41 * 60)), at(41 * 60));
            assertThat(sink.closed).hasSize(1);
        }
    }

    @Nested
    class Fences {

        CompiledFence yard = circle(11, 120.0, 30.0, 500);

        @Test
        void enterAndExitTransitions() {
            rules.set(rules(List.of(yard), rule(1, new RuleParams.FenceInOut(Set.of(), true, true))));
            // 第一个点在外面：只建立基准
            processor.onLocation(CAR, pos(120.02, 30, 30, at(0)), at(0));
            assertThat(sink.raised).isEmpty();
            processor.onLocation(CAR, pos(120.001, 30, 30, at(10)), at(10));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_FENCE_ENTER");
            assertThat(sink.raised.getFirst().getFenceId()).isEqualTo(11L);
            processor.onLocation(CAR, pos(120.001, 30.001, 30, at(20)), at(20));
            assertThat(sink.raised).hasSize(1);
            processor.onLocation(CAR, pos(120.02, 30, 30, at(30)), at(30));
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_FENCE_ENTER");
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_FENCE_ENTER", "PLATFORM_FENCE_EXIT");
        }

        @Test
        void startingInsideIsBaselineNotEnter() {
            rules.set(rules(List.of(yard), rule(1, new RuleParams.FenceInOut(Set.of(), true, false))));
            processor.onLocation(CAR, pos(120.001, 30, 30, at(0)), at(0));
            processor.onLocation(CAR, pos(120.001, 30, 30, at(10)), at(10));
            assertThat(sink.raised).isEmpty();
        }

        @Test
        void overspeedAndStayInsideFence() {
            CompiledFence slow = new CompiledFence(12, "厂区", FenceShape.RECTANGLE,
                    new FenceGeometry.Rectangle(GeoPoint.of(121.0, 31.01), GeoPoint.of(121.01, 31.0)),
                    Schedule.ALWAYS, new TargetScope(Set.of(), Set.of()), 20);
            rules.set(rules(List.of(slow), rule(1, new RuleParams.FenceOverspeed(Set.of(), null, 0)),
                    rule(2, new RuleParams.FenceStay(Set.of(12L), 30))));
            processor.onLocation(CAR, pos(121.005, 31.005, 35, at(0)), at(0));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_FENCE_OVERSPEED");
            processor.onLocation(CAR, pos(121.005, 31.005, 10, at(60)), at(60));
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_FENCE_OVERSPEED");
            processor.onLocation(CAR, pos(121.005, 31.005, 0, at(31 * 60)), at(31 * 60));
            assertThat(sink.raisedTypes()).contains("PLATFORM_FENCE_STAY");
        }

        @Test
        void routeDeviation() {
            CompiledFence route = new CompiledFence(13, "干线", FenceShape.ROUTE,
                    new FenceGeometry.Route(List.of(GeoPoint.of(120.0, 30.0), GeoPoint.of(120.1, 30.0)), 200),
                    Schedule.ALWAYS, new TargetScope(Set.of(), Set.of()), 0);
            rules.set(rules(List.of(route), rule(1, new RuleParams.RouteDeviation(Set.of(), 30))));
            processor.onLocation(CAR, pos(120.05, 30.0005, 60, at(0)), at(0));
            // 偏出 1 公里多
            processor.onLocation(CAR, pos(120.05, 30.01, 60, at(10)), at(10));
            processor.onLocation(CAR, pos(120.05, 30.01, 60, at(30)), at(30));
            assertThat(sink.raised).isEmpty();
            processor.onLocation(CAR, pos(120.05, 30.01, 60, at(45)), at(45));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_ROUTE_DEVIATION");
            assertThat(sink.raised.getFirst().getDetail()).contains("干线");
            processor.onLocation(CAR, pos(120.06, 30.0002, 60, at(60)), at(60));
            assertThat(sink.closedTypes()).containsExactly("PLATFORM_ROUTE_DEVIATION");
        }
    }

    @Nested
    class HotUpdate {

        @Test
        void removedRuleClosesItsAlarmAndNewRuleAppliesImmediately() {
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(80, false, 0))));
            processor.onLocation(CAR, pos(120, 30, 90, at(0)), at(0));
            assertThat(sink.raised).hasSize(1);
            // 规则改成限速 100：90 不再超速
            rules.set(rules(List.of(), rule(1, new RuleParams.Overspeed(100, false, 0))));
            processor.onLocation(CAR, pos(120, 30, 90, at(5)), at(5));
            assertThat(sink.closed).hasSize(1);
            // 删掉全部规则后，新加的停车规则下一个点就生效
            rules.set(rules(List.of(), rule(2, new RuleParams.ParkingTimeout(1, false))));
            processor.onLocation(CAR, pos(120, 30, 0, at(10)), at(10));
            processor.onLocation(CAR, pos(120, 30, 0, at(80)), at(80));
            assertThat(sink.raisedTypes()).containsExactly("PLATFORM_OVERSPEED", "PLATFORM_PARKING_TIMEOUT");
        }

        @Test
        void restoredOpenAlarmContinuesDedup() {
            OpenAlarm restored = new OpenAlarm(42L, AlarmKeys.terminal(0), AlarmCatalog.terminalBit(0), 4, CAR, at(0),
                    pos(120, 30, 0, at(0)), null, null, null, null);
            processor.restore(List.of(restored));
            processor.onLocation(CAR, pos(120, 30, 0, at(60), 1L), at(60));
            assertThat(sink.raised).isEmpty();
            processor.onLocation(CAR, pos(120, 30, 0, at(70), 0), at(70));
            assertThat(sink.closed).singleElement().satisfies(a -> assertThat(a.getId()).isEqualTo(42L));
        }
    }

    @Nested
    class SafetyAndEnergy {

        static SafetyAlarm adas(int status) {
            return new SafetyAlarm(SafetyAlarm.Category.ADAS, 0x01, "前向碰撞报警", 2, status, 1, "AA01", 2, "SU",
                    at(0), Map.of("speed", 60));
        }

        @Test
        void startEndAndInstant() {
            processor.onSafetyAlarm(CAR, adas(1), null, at(0));
            processor.onSafetyAlarm(CAR, adas(1), null, at(1));
            assertThat(sink.raisedTypes()).containsExactly("ADAS_FCW");
            assertThat(sink.raised.getFirst().getLevel()).isEqualTo(AlarmCatalog.SERIOUS);
            assertThat(sink.raised.getFirst().getAlarmKey()).isEqualTo("AA01");
            processor.onSafetyAlarm(CAR, adas(2), null, at(3));
            assertThat(sink.closed).hasSize(1);
            // 没有开始结束之分的事件：开始即结束
            processor.onSafetyAlarm(CAR, new SafetyAlarm(SafetyAlarm.Category.DSM, 0x03, "抽烟报警", 1, 0, 2, "BB",
                    0, "SU", at(5), Map.of()), null, at(5));
            assertThat(sink.raisedTypes()).containsExactly("ADAS_FCW", "DSM_SMOKING");
            assertThat(sink.closed).hasSize(2);
            assertThat(processor.open(CAR.terminalId())).isEmpty();
        }

        @Test
        void startWithoutEndIsClosedByStaleCheck() {
            processor.onSafetyAlarm(CAR, adas(1), null, at(0));
            processor.closeStale(at(5 * 60));
            assertThat(sink.closed).isEmpty();
            processor.closeStale(at(11 * 60));
            assertThat(sink.closed).hasSize(1);
        }

        @Test
        void energyAlarmBitsByLevel() {
            DeviceRef tbox = new DeviceRef("LSVAB2BR0MN000001", 2L, 100L, "浙A12345", 2, "LSVAB2BR0MN000001", 1L);
            processor.onEnergy(tbox, Map.of("alarm", Map.of("level", 3, "flags", 1L << 4 | 1L << 11)), at(0));
            assertThat(sink.raisedTypes()).containsExactlyInAnyOrder("ENERGY_SOC_LOW", "ENERGY_INSULATION");
            assertThat(sink.raised).allMatch(a -> a.getLevel() == AlarmCatalog.URGENT);
            processor.onEnergy(tbox, Map.of("vehicle", Map.of("soc", 30)), at(10));
            assertThat(sink.closed).isEmpty();
            processor.onEnergy(tbox, Map.of("alarm", Map.of("level", 1, "flags", 1L << 11)), at(20));
            assertThat(sink.closedTypes()).containsExactly("ENERGY_SOC_LOW");
            processor.onEnergy(tbox, Map.of("obd", Map.of("mil", 1)), at(30));
            assertThat(sink.raisedTypes()).contains("ENERGY_MIL");
        }
    }

    @Nested
    class Robustness {

        @Test
        void futureGpsTimeDoesNotFreezeTheState() {
            // 终端时钟错乱报来一年后的点：不能把它记成「最新」，否则之后正常的点都被当成乱序丢掉
            processor.onLocation(CAR, pos(120, 30, 10, at(0).plus(Duration.ofDays(365)), 1L), at(0));
            assertThat(sink.raisedTypes()).containsExactly("TERMINAL_EMERGENCY");
            processor.onLocation(CAR, pos(120, 30, 10, at(10), 0), at(10));
            assertThat(sink.closedTypes()).containsExactly("TERMINAL_EMERGENCY");
        }

        @Test
        void restoredAlarmsOfOfflineTerminalAreClosedAtLastSeen() {
            // 停机前还开着的报警，重启后终端一直没再上线：按最后一次看到的时间结束，离线超时报警不动
            OpenAlarm overspeed = new OpenAlarm(1L, AlarmKeys.platform(AlarmCatalog.PLATFORM_OVERSPEED),
                    AlarmCatalog.PLATFORM_OVERSPEED, 2, CAR, at(0), pos(120, 30, 90, at(0)), "超速", 7L, null, null,
                    pos(120, 30, 95, at(60)), at(60), 95, 3);
            OpenAlarm offline = new OpenAlarm(2L, AlarmKeys.OFFLINE, AlarmCatalog.PLATFORM_OFFLINE_TIMEOUT, 2, CAR,
                    at(0), null, "离线", 8L, null, null);
            processor.restore(List.of(overspeed, offline));

            processor.closeWhileOffline(CAR, at(3600));

            assertThat(sink.closed).containsExactly(overspeed);
            assertThat(overspeed.getEndedAt()).isEqualTo(at(60));
            assertThat(processor.open(CAR.terminalId())).containsExactly(offline);
        }

        @Test
        void alarmsAfterOfflineSnapshotAreKept() {
            // 影子还显示离线、终端其实已经重连并报了新报警：不能被误关
            processor.onLocation(CAR, pos(120, 30, 10, at(100), 1L), at(100));
            processor.closeWhileOffline(CAR, at(50));
            assertThat(sink.closed).isEmpty();
        }
    }
}
