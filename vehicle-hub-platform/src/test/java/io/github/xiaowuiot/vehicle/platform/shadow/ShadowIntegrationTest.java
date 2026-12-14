package io.github.xiaowuiot.vehicle.platform.shadow;

import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * 设备影子：事件 → 内存状态（含传感器模板解析）→ 定时落库 → 从库里恢复；上下线记录。
 */
class ShadowIntegrationTest extends IntegrationTestSupport {

    @Autowired
    EventBus bus;
    @Autowired
    DeviceDirectory directory;
    @Autowired
    ShadowService shadows;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    OnlineLogRepository onlineLogs;

    @Test
    void eventsUpdateShadowPersistAndRestore() throws Exception {
        String token = admin();
        String s = suffix();
        String terminalId = "138" + s + "77";
        // 传感器模板：透传类型 0xF1 的前两个字节是温度（×0.1 − 40），第 3 字节是湿度
        long templateId = createdId(call(HttpMethod.POST, "/api/v1/sensor-templates", token, Map.of("name", "冷链" + s,
                "fields", List.of(
                        Map.of("key", "temp", "name", "温度", "source", "PASS_THROUGH", "selector", 0xF1, "offset", 0,
                                "length", 0, "type", "U16", "scale", 0.1, "addend", -40, "unit", "℃"),
                        Map.of("key", "humidity", "name", "湿度", "source", "PASS_THROUGH", "selector", 0xF1,
                                "offset", 2, "length", 0, "type", "U8", "unit", "%"))), 200));
        long modelId = createdId(call(HttpMethod.POST, "/api/v1/terminal-models", token, Map.of("maker", "TEST" + s,
                "model", "COLD-1", "sensorTemplateId", templateId, "videoChannels", 4), 200));
        long vehicleId = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "浙A" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long terminalPk = createdId(call(HttpMethod.POST, "/api/v1/terminals", token,
                Map.of("terminalId", terminalId, "orgId", 1, "modelId", modelId), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + terminalPk + "/bind", token, Map.of("vehicleId", vehicleId), 200);

        DeviceRef ref = directory.resolve(terminalId);
        Instant now = Instant.now();
        bus.publish(new HubEvent.DeviceConnected(ref, new DeviceSession(terminalId, Protocol.JT808, "2019", "node-1",
                "10.0.0.8:40000", now, now), now));
        bus.publish(new HubEvent.LocationReported(ref, Position.builder().lng(120.15).lat(30.28).speed(0)
                .gpsTime(now.minusSeconds(3)).statusFlags(0b11).alarmFlags(1).build(), false, now));
        // 补传的旧点不覆盖最新位置
        bus.publish(new HubEvent.LocationReported(ref, Position.builder().lng(121).lat(31).speed(50)
                .gpsTime(now.minusSeconds(3600)).statusFlags(0b11).build(), true, now));
        // 0x00FA = 250 → 250×0.1−40 = −15℃；0x37 = 55%
        bus.publish(new HubEvent.PassThroughReported(ref, 0xF1, Map.of(), "00FA37", now));
        bus.publish(new HubEvent.DriverReported(ref, new DriverIdentity(1, now, 0, "张三", "C1234567", "发证机关",
                "20301231", null), now));
        bus.publish(new HubEvent.SafetyAlarmReported(ref, new SafetyAlarm(SafetyAlarm.Category.DSM, 0x01, "疲劳驾驶", 2, 1,
                7, "AABBCC", 3, "SU", now, Map.of("fatigue", 8)), null, now));
        // 排放数据：实时的进最新状态，补发的历史数据不能盖掉它
        bus.publish(new HubEvent.EnergyReported(ref, Protocol.HJ1239, "LSVAU2180N2123456", 0x02,
                Map.of("stream", Map.of("urea", 60.0)), now, now));
        bus.publish(new HubEvent.EnergyReported(ref, Protocol.HJ1239, "LSVAU2180N2123456", HubEvent.EnergyReported.REISSUE,
                Map.of("stream", Map.of("urea", 15.0)), now.minusSeconds(3600), now));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            DeviceShadow shadow = shadows.get(terminalId).orElseThrow();
            assertThat(shadow.energy()).containsEntry("stream", Map.of("urea", 60.0));
            assertThat(shadow.online()).isTrue();
            assertThat(shadow.remoteAddress()).isEqualTo("10.0.0.8:40000");
            assertThat(shadow.position().lng()).isEqualTo(120.15);
            assertThat(shadow.sensors()).containsEntry("temp", -15.0).containsEntry("humidity", 55L);
            assertThat(shadow.driver().name()).isEqualTo("张三");
            assertThat(shadow.safetyAlarm().typeName()).isEqualTo("疲劳驾驶");
        });

        JsonNode detail = call(HttpMethod.GET, "/api/v1/monitor/vehicles/" + vehicleId, token, null, 200);
        assertThat(detail.at("/data/status/status").asString()).isEqualTo("PARKED");
        assertThat(detail.at("/data/status/alarming").asBoolean()).isTrue();
        assertThat(detail.at("/data/status/driverName").asString()).isEqualTo("张三");
        assertThat(detail.at("/data/terminals/0/sensors/temp").asDouble()).isEqualTo(-15.0);

        // 定时落库后，用新的存储实例从库里恢复，状态一致
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            DeviceShadow restored = new DeviceStateStore(jdbc, json).loadAll().stream()
                    .filter(x -> x.terminalId().equals(terminalId)).findFirst().orElseThrow();
            assertThat(restored.device().vehicleId()).isEqualTo(vehicleId);
            assertThat(restored.online()).isTrue();
            assertThat(restored.position().lng()).isEqualTo(120.15);
            assertThat(restored.position().alarmFlags()).isEqualTo(1L);
            assertThat(restored.sensors()).containsKey("temp");
            assertThat(restored.driver().certificateNo()).isEqualTo("C1234567");
            assertThat(restored.safetyAlarm().alarmKey()).isEqualTo("AABBCC");
        });

        bus.publish(new HubEvent.DeviceDisconnected(ref, Protocol.JT808, "心跳超时", Instant.now()));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(shadows.get(terminalId).orElseThrow().online()).isFalse();
            assertThat(onlineLogs.findAll().stream().filter(l -> l.getTerminalId().equals(terminalId)))
                    .extracting(OnlineLog::isOnline, OnlineLog::getReason)
                    .containsExactlyInAnyOrder(tuple(true, "上线"),
                            tuple(false, "心跳超时"));
        });

        // 主动安全报警、插拔卡记录都存了表
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode alarms = call(HttpMethod.GET, "/api/v1/safety-alarms?terminalId=" + terminalId, token, null, 200);
            assertThat(alarms.at("/data/total").asInt()).isEqualTo(1);
            JsonNode drivers = call(HttpMethod.GET, "/api/v1/driver-events?terminalId=" + terminalId, token, null, 200);
            assertThat(drivers.at("/data/items/0/driverName").asString()).isEqualTo("张三");
        });
    }
}
