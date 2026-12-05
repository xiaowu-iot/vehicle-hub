package io.github.xiaowuiot.vehicle.platform.notify;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 围栏接口（坐标转换、被规则引用不能删）和通知链路：Webhook 渠道测试发送（带签名）、报警产生后按策略推到渠道。
 */
class FenceNotifyIntegrationTest extends IntegrationTestSupport {

    @Autowired
    EventBus bus;
    @Autowired
    DeviceDirectory directory;

    record Received(String body, String timestamp, String signature) {
    }

    HttpServer server;
    final List<Received> received = new CopyOnWriteArrayList<>();
    String token;

    @BeforeEach
    void setUp() throws Exception {
        token = admin();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(body, exchange.getRequestHeaders().getFirst("X-VH-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-VH-Signature")));
            byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void fenceCrudWithCoordinateConversionAndUsageCheck() throws Exception {
        String s = suffix();
        long fenceId = createdId(call(HttpMethod.POST, "/api/v1/fences", token, Map.of("name", "停车场" + s,
                "shape", "CIRCLE", "points", List.of(Map.of("lng", 120.15, "lat", 30.28)), "coord", "GCJ02",
                "radius", 300, "maxSpeed", 20), 200));
        JsonNode wgs = call(HttpMethod.GET, "/api/v1/fences/" + fenceId, token, null, 200);
        // 存的是 WGS84：和高德坐标差几百米
        assertThat(wgs.at("/data/points/0/lng").asDouble()).isNotEqualTo(120.15).isBetween(120.14, 120.15);
        JsonNode gcj = call(HttpMethod.GET, "/api/v1/fences/" + fenceId + "?coord=GCJ02", token, null, 200);
        assertThat(gcj.at("/data/points/0/lng").asDouble()).isCloseTo(120.15, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(gcj.at("/data/terminalAreaId").asLong()).isPositive();

        call(HttpMethod.POST, "/api/v1/fences", token, Map.of("name", "坏的" + s, "shape", "POLYGON",
                "points", List.of(Map.of("lng", 120.1, "lat", 30.2), Map.of("lng", 120.2, "lat", 30.2))), 400);

        long ruleId = createdId(call(HttpMethod.POST, "/api/v1/alarm-rules", token, Map.of("name", "进出" + s,
                "params", Map.of("type", "FENCE_IN_OUT", "fenceIds", List.of(fenceId), "alarmOnEnter", true)), 200));
        JsonNode inUse = call(HttpMethod.DELETE, "/api/v1/fences/" + fenceId, token, null, 409);
        assertThat(inUse.at("/code").asInt()).isEqualTo(20403);
        call(HttpMethod.DELETE, "/api/v1/alarm-rules/" + ruleId, token, null, 200);
        call(HttpMethod.DELETE, "/api/v1/fences/" + fenceId, token, null, 200);
    }

    @Test
    void webhookTestSendAndAlarmNotification() throws Exception {
        String s = suffix();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
        long channelId = createdId(call(HttpMethod.POST, "/api/v1/notify/channels", token, Map.of("name", "钩子" + s,
                "config", Map.of("type", "WEBHOOK", "url", url, "secret", "k" + s)), 200));
        JsonNode channels = call(HttpMethod.GET, "/api/v1/notify/channels", token, null, 200);
        assertThat(channels.toString()).doesNotContain("k" + s);

        JsonNode test = call(HttpMethod.POST, "/api/v1/notify/channels/" + channelId + "/test", token, null, 200);
        assertThat(test.at("/data/success").asBoolean()).isTrue();
        Received first = received.getFirst();
        String expected = HexFormat.of().formatHex(ChannelDispatcher.hmac("k" + s, first.timestamp() + "." + first.body()));
        assertThat(first.signature()).isEqualTo(expected);
        assertThat(first.body()).contains("\"event\":\"test\"");

        call(HttpMethod.POST, "/api/v1/notify/policies", token, Map.of("name", "紧急报警" + s,
                "alarmTypes", List.of("TERMINAL_EMERGENCY"), "channelIds", List.of(channelId), "throttleMinutes", 10,
                "titleTemplate", "{plateNo} {typeName}"), 200);

        String terminalId = "138" + s + "44";
        long vehicleId = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "闽A" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long terminalPk = createdId(call(HttpMethod.POST, "/api/v1/terminals", token,
                Map.of("terminalId", terminalId, "orgId", 1), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + terminalPk + "/bind", token, Map.of("vehicleId", vehicleId), 200);
        DeviceRef ref = directory.resolve(terminalId);
        Instant t0 = Instant.now().minusSeconds(30);
        bus.publish(new HubEvent.LocationReported(ref, Position.builder().lng(119.3).lat(26.08).speed(0)
                .gpsTime(t0).statusFlags(0b11).alarmFlags(1).build(), false, t0));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(received)
                .anyMatch(r -> r.body().contains("alarm.raised") && r.body().contains(terminalId)
                        && r.body().contains("TERMINAL_EMERGENCY")));
        // 同车同类型 10 分钟内再报（结束后又产生）不再通知
        bus.publish(new HubEvent.LocationReported(ref, Position.builder().lng(119.3).lat(26.08).speed(0)
                .gpsTime(t0.plusSeconds(5)).statusFlags(0b11).alarmFlags(0).build(), false, t0.plusSeconds(5)));
        bus.publish(new HubEvent.LocationReported(ref, Position.builder().lng(119.3).lat(26.08).speed(0)
                .gpsTime(t0.plusSeconds(10)).statusFlags(0b11).alarmFlags(1).build(), false, t0.plusSeconds(10)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode records = call(HttpMethod.GET, "/api/v1/notify/records?channelId=" + channelId, token, null, 200);
            assertThat(records.at("/data/total").asInt()).isEqualTo(2);
            assertThat(records.at("/data/items/0/status").asString()).isEqualTo("SUCCESS");
        });
        Thread.sleep(500);
        assertThat(received.stream().filter(r -> r.body().contains(terminalId))).hasSize(1);
    }
}
