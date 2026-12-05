package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import io.github.xiaowuiot.vehicle.platform.report.DailyStatService;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;
import io.github.xiaowuiot.vehicle.platform.track.TrackStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 端到端：建车和规则 → 总线上发一串位置 → 产生超速报警（总线收到 AlarmRaised、落库）→ 处置（收到 AlarmHandled）
 * → 改规则热更新后报警结束；终端报警位 + 下发 0x8203；日统计补算。
 */
class AlarmEndToEndTest extends IntegrationTestSupport {

    @Autowired
    EventBus bus;
    @Autowired
    DeviceDirectory directory;
    @Autowired
    TrackStore trackStore;
    @Autowired
    DailyStatService dailyStats;
    @Autowired
    ZoneId zone;

    final List<HubEvent.PlatformEvent> events = new CopyOnWriteArrayList<>();
    EventBus.Subscription subscription;
    String token;
    String terminalId;
    long vehicleId;
    DeviceRef ref;

    @BeforeEach
    void setUp() throws Exception {
        token = admin();
        String s = suffix();
        terminalId = "138" + s + "55";
        vehicleId = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "苏E" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long terminalPk = createdId(call(HttpMethod.POST, "/api/v1/terminals", token,
                Map.of("terminalId", terminalId, "orgId", 1), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + terminalPk + "/bind", token, Map.of("vehicleId", vehicleId), 200);
        ref = directory.resolve(terminalId);
        subscription = bus.subscribe(new EventBus.Spec("test-alarm-" + s,
                EnumSet.of(EventType.ALARM_RAISED, EventType.ALARM_CLOSED, EventType.ALARM_HANDLED), 1000,
                EventBus.Overflow.DROP_NEWEST, 1, 1), e -> {
            if (e instanceof HubEvent.PlatformEvent p && p.device().terminalId().equals(terminalId)) {
                events.add(p);
            }
        });
    }

    @AfterEach
    void tearDown() {
        subscription.close();
    }

    private Position pos(double speed, Instant t, long alarmFlags) {
        return Position.builder().lng(118.78).lat(32.04).speed(speed).gpsTime(t).statusFlags(0b11)
                .alarmFlags(alarmFlags).build();
    }

    private <T extends HubEvent.PlatformEvent> T awaitEvent(Class<T> type, String alarmType) {
        return await().atMost(Duration.ofSeconds(10)).until(() -> events.stream()
                .filter(type::isInstance).map(type::cast)
                .filter(e -> e.alarm().type().equals(alarmType)).findFirst().orElse(null), java.util.Objects::nonNull);
    }

    @Test
    void overspeedRaisedHandledAndHotUpdated() throws Exception {
        long ruleId = createdId(call(HttpMethod.POST, "/api/v1/alarm-rules", token, Map.of(
                "name", "限速 80", "params", Map.of("type", "OVERSPEED", "speedLimit", 80, "durationSeconds", 10),
                "vehicleIds", List.of(vehicleId), "level", 3), 200));
        JsonNode rule = call(HttpMethod.GET, "/api/v1/alarm-rules/" + ruleId, token, null, 200);
        assertThat(rule.at("/data/params/type").asString()).isEqualTo("OVERSPEED");
        assertThat(rule.at("/data/ruleType").asString()).isEqualTo("OVERSPEED");

        Instant t0 = Instant.now().minusSeconds(120);
        bus.publish(new HubEvent.DeviceConnected(ref, new DeviceSession(terminalId, Protocol.JT808, "2019", "n1",
                "10.0.0.9:5000", t0, t0), t0));
        for (int i = 0; i <= 4; i++) {
            bus.publish(new HubEvent.LocationReported(ref, pos(95 + i, t0.plusSeconds(i * 5L), 0), false,
                    t0.plusSeconds(i * 5L)));
        }
        // 补传点不参与判断
        bus.publish(new HubEvent.LocationReported(ref, pos(150, t0.minusSeconds(3600), 0), true, t0));

        HubEvent.AlarmRaised raised = awaitEvent(HubEvent.AlarmRaised.class, "PLATFORM_OVERSPEED");
        assertThat(raised.alarm().level()).isEqualTo(3);
        assertThat(raised.alarm().device().vehicleId()).isEqualTo(vehicleId);
        assertThat(raised.alarm().startedAt()).isEqualTo(t0.plusSeconds(10));
        assertThat(raised.alarm().position()).isNotNull();
        assertThat(raised.alarm().detail()).contains("限速 80");
        long alarmId = raised.alarm().alarmId();

        // 落库后能查到（批量异步写）
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode page = call(HttpMethod.GET, "/api/v1/alarms?terminalId=" + terminalId, token, null, 200);
            assertThat(page.at("/data/total").asInt()).isEqualTo(1);
            assertThat(page.at("/data/items/0/type").asString()).isEqualTo("PLATFORM_OVERSPEED");
            assertThat(page.at("/data/items/0/active").asBoolean()).isTrue();
        });
        assertThat(events.stream().filter(e -> e instanceof HubEvent.AlarmRaised)).hasSize(1);

        JsonNode handled = call(HttpMethod.POST, "/api/v1/alarms/" + alarmId + "/handle", token,
                Map.of("result", "CONFIRMED", "remark", "已电话提醒驾驶员"), 200);
        assertThat(handled.at("/data/success").asBoolean()).isTrue();
        HubEvent.AlarmHandled he = awaitEvent(HubEvent.AlarmHandled.class, "PLATFORM_OVERSPEED");
        assertThat(he.result()).isEqualTo("CONFIRMED");
        assertThat(he.operator()).isEqualTo("admin");
        assertThat(he.alarm().alarmId()).isEqualTo(alarmId);

        JsonNode detail = call(HttpMethod.GET, "/api/v1/alarms/" + alarmId, token, null, 200);
        assertThat(detail.at("/data/alarm/handleStatus").asString()).isEqualTo("CONFIRMED");
        assertThat(detail.at("/data/handles/0/remark").asString()).isEqualTo("已电话提醒驾驶员");

        JsonNode stats = call(HttpMethod.GET, "/api/v1/alarms/stats?groupBy=TYPE&terminalId=" + terminalId, token,
                null, 200);
        assertThat(stats.at("/data/total").asInt()).isEqualTo(1);
        assertThat(stats.at("/data/items/0/key").asString()).isEqualTo("PLATFORM_OVERSPEED");

        // 热更新：限速改成 120，下一个点（100 km/h）就不算超速，报警结束
        call(HttpMethod.PUT, "/api/v1/alarm-rules/" + ruleId, token, Map.of(
                "name", "限速 120", "params", Map.of("type", "OVERSPEED", "speedLimit", 120, "durationSeconds", 10),
                "vehicleIds", List.of(vehicleId), "level", 3), 200);
        bus.publish(new HubEvent.LocationReported(ref, pos(100, t0.plusSeconds(30), 0), false, t0.plusSeconds(30)));
        HubEvent.AlarmClosed closed = awaitEvent(HubEvent.AlarmClosed.class, "PLATFORM_OVERSPEED");
        assertThat(closed.alarm().endedAt()).isEqualTo(t0.plusSeconds(30));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode page = call(HttpMethod.GET, "/api/v1/alarms?active=false&terminalId=" + terminalId, token, null,
                    200);
            assertThat(page.at("/data/total").asInt()).isEqualTo(1);
            assertThat(page.at("/data/items/0/durationSeconds").asLong()).isEqualTo(20);
            assertThat(page.at("/data/items/0/maxSpeed").asDouble()).isEqualTo(99.0);
        });

        call(HttpMethod.DELETE, "/api/v1/alarm-rules/" + ruleId, token, null, 200);
    }

    @Test
    void terminalAlarmBitWithManualConfirm() throws Exception {
        Instant t0 = Instant.now().minusSeconds(60);
        bus.publish(new HubEvent.LocationReported(ref, pos(0, t0, 1L), false, t0));
        HubEvent.AlarmRaised raised = awaitEvent(HubEvent.AlarmRaised.class, "TERMINAL_EMERGENCY");
        long alarmId = raised.alarm().alarmId();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                call(HttpMethod.GET, "/api/v1/alarms/" + alarmId, token, null, 200));

        JsonNode result = call(HttpMethod.POST, "/api/v1/alarms/handle", token, Map.of("ids", List.of(alarmId),
                "result", "RESOLVED", "confirmToTerminal", true), 200);
        assertThat(result.at("/data/0/success").asBoolean()).isTrue();
        long commandId = result.at("/data/0/confirmCommandId").asLong();
        assertThat(commandId).isPositive();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode cmd = call(HttpMethod.GET, "/api/v1/commands/" + commandId, token, null, 200);
            assertThat(cmd.at("/data/commandType").asString()).isEqualTo("CONFIRM_ALARM");
            assertThat(cmd.at("/data/status").asString()).isEqualTo("SUCCESS");
        });
        awaitEvent(HubEvent.AlarmHandled.class, "TERMINAL_EMERGENCY");

        // 终端收到确认后清掉报警位：下降沿结束
        bus.publish(new HubEvent.LocationReported(ref, pos(0, t0.plusSeconds(10), 0), false, t0.plusSeconds(10)));
        awaitEvent(HubEvent.AlarmClosed.class, "TERMINAL_EMERGENCY");
    }

    @Test
    void dailyStatRecompute() throws Exception {
        LocalDate day = LocalDate.now(zone).minusDays(3);
        Instant start = day.atStartOfDay(zone).toInstant().plusSeconds(9 * 3600);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i <= 30; i++) {
            Instant t = start.plusSeconds(i * 60L);
            points.add(new TrackPoint(vehicleId, terminalId, t, t, 118.78 + i * 0.01, 32.04, 0, 55, 90,
                    500.0 + i, 0, 0b11, false));
        }
        trackStore.append(points);
        var run = dailyStats.compute(day, vehicleId);
        assertThat(run.rows()).isEqualTo(1);
        JsonNode daily = call(HttpMethod.GET, "/api/v1/reports/daily?vehicleId=" + vehicleId + "&from=" + day
                + "&to=" + day, token, null, 200);
        assertThat(daily.at("/data/total").asInt()).isEqualTo(1);
        assertThat(daily.at("/data/items/0/mileageKm").asDouble()).isEqualTo(30.0);
        assertThat(daily.at("/data/items/0/driveSeconds").asLong()).isEqualTo(1800);
        JsonNode mileage = call(HttpMethod.GET, "/api/v1/reports/mileage?vehicleId=" + vehicleId + "&from=" + day
                + "&to=" + day, token, null, 200);
        assertThat(mileage.at("/data/items/0/mileageKm").asDouble()).isEqualTo(30.0);
        // 再算一遍是幂等的
        dailyStats.compute(day, vehicleId);
        assertThat(call(HttpMethod.GET, "/api/v1/reports/daily?vehicleId=" + vehicleId + "&from=" + day + "&to=" + day,
                token, null, 200).at("/data/total").asInt()).isEqualTo(1);
        JsonNode trends = call(HttpMethod.GET, "/api/v1/dashboard/trends?days=7", token, null, 200);
        assertThat(trends.at("/data").size()).isEqualTo(7);
    }
}
