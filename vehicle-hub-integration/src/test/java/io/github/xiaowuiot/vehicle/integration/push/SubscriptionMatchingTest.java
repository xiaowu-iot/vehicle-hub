package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.integration.push.FilterCondition.Operator;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubscriptionMatchingTest {

    private static final Instant NOW = Instant.parse("2026-12-04T08:00:00Z");
    private static final DeviceRef CAR = new DeviceRef("13800138000", 1L, 100L, "粤B12345", 2, null, 7L);

    private static Map<String, Object> location(double speed) {
        Position p = Position.builder().lng(114.05).lat(22.54).speed(speed).direction(90).gpsTime(NOW).statusFlags(3).build();
        return StandardMessages.withId(StandardMessages.render(new HubEvent.LocationReported(CAR, p, false, NOW)), 99);
    }

    @Test
    void numericFilters() {
        var overspeed = SubscriptionIndex.allOf(List.of(new FilterCondition("data.speed", Operator.GT, 80)));
        assertThat(overspeed.test(location(81))).isTrue();
        assertThat(overspeed.test(location(80))).isFalse();
        // JSON 里写成字符串的数字也认
        var ge = SubscriptionIndex.allOf(List.of(new FilterCondition("data.speed", Operator.GE, "80")));
        assertThat(ge.test(location(80))).isTrue();
        // 字段不存在：比较类条件不成立
        var missing = SubscriptionIndex.allOf(List.of(new FilterCondition("data.nope", Operator.LT, 1)));
        assertThat(missing.test(location(0))).isFalse();
    }

    @Test
    void setAndExistenceFiltersAreAnded() {
        AlarmInfo alarm = new AlarmInfo(5L, CAR, AlarmInfo.Source.ACTIVE_SAFETY, "ADAS_FCW", "前向碰撞", 3, null, NOW, null, null);
        Map<String, Object> m = StandardMessages.render(new HubEvent.AlarmRaised(alarm, NOW));
        var filter = SubscriptionIndex.allOf(List.of(
                new FilterCondition("data.alarmType", Operator.IN, List.of("ADAS_FCW", "ADAS_LDW")),
                new FilterCondition("data.level", Operator.GE, 2),
                new FilterCondition("device.plateNo", Operator.CONTAINS, "粤B"),
                new FilterCondition("data.endedAt", Operator.NOT_EXISTS, null)));
        assertThat(filter.test(m)).isTrue();
        var notIn = SubscriptionIndex.allOf(List.of(new FilterCondition("data.alarmType", Operator.NOT_IN, List.of("ADAS_FCW"))));
        assertThat(notIn.test(m)).isFalse();
        // 组织 ID 输出成字符串，按数值比也相等
        var org = SubscriptionIndex.allOf(List.of(new FilterCondition("device.orgId", Operator.EQ, 7)));
        assertThat(org.test(m)).isTrue();
    }

    @Test
    void invalidFiltersRejectedAtSaveTime() {
        assertThatThrownBy(() -> new FilterCondition("data.speed", Operator.GT, "fast").compile())
                .isInstanceOf(BizException.class).hasMessageContaining("必须是数字");
        assertThatThrownBy(() -> new FilterCondition("data.alarmType", Operator.IN, "ADAS").compile())
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> new FilterCondition("data.speed", Operator.EQ, null).compile())
                .isInstanceOf(BizException.class);
    }

    @Test
    void templateSelectsAndRenamesKeepingId() {
        PushTemplate t = new PushTemplate(List.of(
                new PushTemplate.FieldMapping("device.plateNo", "plate"),
                new PushTemplate.FieldMapping("data.speed", "gps.spd"),
                new PushTemplate.FieldMapping("data.lng", null),
                new PushTemplate.FieldMapping("data.notThere", "x")));
        Map<String, Object> out = t.compile().apply(location(60.5));
        assertThat(out).containsOnlyKeys("id", "plate", "gps", "lng");
        assertThat(out.get("id")).isEqualTo("99");
        assertThat(out.get("plate")).isEqualTo("粤B12345");
        assertThat(out.get("gps")).isEqualTo(Map.of("spd", 60.5));
        // 空模板就是标准报文
        assertThat(new PushTemplate(null).compile()).isSameAs(UnaryOperator.identity());
    }

    @Test
    void indexRoutesByTypeAndScope() {
        var location = new SubscriptionIndex.Compiled(1, "loc", 10, Set.of(EventType.LOCATION),
                VehicleScope.all(false), m -> true, UnaryOperator.identity());
        var alarms = new SubscriptionIndex.Compiled(2, "alarm", 20, Set.of(EventType.ALARM_RAISED, EventType.LOCATION),
                new VehicleScope(VehicleScope.Type.ORG, Set.of(8L), false), m -> true, UnaryOperator.identity());
        SubscriptionIndex index = new SubscriptionIndex(List.of(location, alarms));
        assertThat(index.forType(EventType.LOCATION)).hasSize(2);
        assertThat(index.forType(EventType.ALARM_RAISED)).containsExactly(alarms);
        assertThat(index.forType(EventType.DRIVER)).isEmpty();
        assertThat(Arrays.stream(index.forType(EventType.LOCATION)).filter(s -> s.scope().matches(CAR)))
                .containsExactly(location);
    }

    @Test
    void everyEventTypeRendersAndSerializes() {
        JsonMapper json = JsonMapper.builder().build();
        for (EventType type : EventType.values()) {
            HubEvent sample = SampleEvents.of(type, NOW);
            Map<String, Object> m = StandardMessages.withId(StandardMessages.render(sample), 1L);
            assertThat(m).containsKeys("id", "type", "occurredAt", "device", "data");
            assertThat(m.get("type")).isEqualTo(type.code());
            String text = json.writeValueAsString(m);
            // 国标上报的终端号是 20 位设备编码
            assertThat(text).contains(type == EventType.GB28181 ? "\"terminalId\":\"34020000001320000001\""
                    : "\"terminalId\":\"13800138000\"");
        }
        Map<String, Object> loc = StandardMessages.render(SampleEvents.of(EventType.LOCATION, NOW));
        @SuppressWarnings("unchecked")
        Map<String, Object> device = (Map<String, Object>) loc.get("device");
        // 64 位 ID 输出成字符串
        assertThat(device.get("vehicleId")).isEqualTo("2000001");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) loc.get("data");
        assertThat(data).containsEntry("speed", 62.5).containsEntry("replay", false);
    }
}
