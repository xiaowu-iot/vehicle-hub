package io.github.xiaowuiot.vehicle.platform;

import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 接口级流程：登录 → 建车 → 绑终端 → 终端上报位置 → 监控列表、轨迹、指令；以及数据权限。
 */
class PlatformApiIntegrationTest extends IntegrationTestSupport {

    @Autowired
    EventBus bus;
    @Autowired
    DeviceDirectory directory;

    @Test
    void loginCreateVehicleAndSeeItOnMonitor() throws Exception {
        String token = admin();
        String s = suffix();
        String plate = "京A" + s.substring(1);
        String terminalId = "138" + s + "01";

        long vehicleId = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", plate, "plateColor", 2, "orgId", 1, "vehicleType", "重型货车"), 200));
        long terminalPk = createdId(call(HttpMethod.POST, "/api/v1/terminals", token,
                Map.of("terminalId", terminalId, "orgId", 1), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + terminalPk + "/bind", token, Map.of("vehicleId", vehicleId), 200);

        // 还没上线：监控列表里是「从未上线」
        JsonNode before = call(HttpMethod.GET, "/api/v1/monitor/vehicles?keyword=" + plate, token, null, 200);
        assertThat(before.at("/data/total").asInt()).isEqualTo(1);
        assertThat(before.at("/data/items/0/status").asString()).isEqualTo("NEVER");

        // 终端上报位置（接入层会做的事：查目录、发事件）
        DeviceRef ref = directory.resolve(terminalId);
        assertThat(ref.vehicleId()).isEqualTo(vehicleId);
        assertThat(ref.plateNo()).isEqualTo(plate);
        Instant gpsTime = Instant.now().minusSeconds(5);
        Position p = Position.builder().lng(116.397).lat(39.909).speed(42.5).direction(90).altitude(50)
                .gpsTime(gpsTime).statusFlags(0b11).mileage(1234.5).build();
        bus.publish(new HubEvent.LocationReported(ref, p, false, Instant.now()));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode list = call(HttpMethod.GET, "/api/v1/monitor/vehicles?keyword=" + plate, token, null, 200);
            JsonNode item = list.at("/data/items/0");
            assertThat(item.get("online").asBoolean()).isTrue();
            assertThat(item.get("status").asString()).isEqualTo("DRIVING");
            assertThat(item.get("lng").asDouble()).isEqualTo(116.397);
            assertThat(item.get("terminalId").asString()).isEqualTo(terminalId);
        });

        JsonNode detail = call(HttpMethod.GET, "/api/v1/monitor/vehicles/" + vehicleId + "?coord=GCJ02", token, null, 200);
        assertThat(detail.at("/data/status/lng").asDouble()).isNotEqualTo(116.397);
        JsonNode summary = call(HttpMethod.GET, "/api/v1/monitor/summary", token, null, 200);
        assertThat(summary.at("/data/driving").asInt()).isGreaterThanOrEqualTo(1);
        call(HttpMethod.GET, "/api/v1/dashboard/summary", token, null, 200);

        // 轨迹异步攒批写入
        String range = "&from=" + gpsTime.minusSeconds(60) + "&to=" + gpsTime.plusSeconds(60);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode track = call(HttpMethod.GET, "/api/v1/tracks?vehicleId=" + vehicleId + range, token, null, 200);
            assertThat(track.at("/data/points")).hasSize(1);
            assertThat(track.at("/data/points/0/mileage").asDouble()).isEqualTo(1234.5);
        });

        // 指令：同步等应答（测试里的假网关立即成功）
        JsonNode command = call(HttpMethod.POST, "/api/v1/commands", token, Map.of("terminalId", terminalId,
                "command", Map.of("type", "SEND_TEXT", "flags", 12, "textType", 1, "text", "请注意安全")), 200);
        assertThat(command.at("/data/status").asString()).isEqualTo("SUCCESS");
        assertThat(command.at("/data/commandName").asString()).isEqualTo("文本下发");
        assertThat(command.at("/data/payload").asString()).contains("\"textType\":1").contains("请注意安全");
        // 视频类指令不在这里开放
        call(HttpMethod.POST, "/api/v1/commands", token, Map.of("terminalId", terminalId,
                "command", Map.of("type", "START_LIVE", "channel", 1)), 400);
    }

    @Test
    void dataScopeLimitsWhatUsersSee() throws Exception {
        String token = admin();
        String s = suffix();
        long orgA = createdId(call(HttpMethod.POST, "/api/v1/orgs", token, Map.of("name", "A公司" + s, "parentId", 1), 200));
        long orgA1 = createdId(call(HttpMethod.POST, "/api/v1/orgs", token, Map.of("name", "A一队" + s, "parentId", orgA), 200));
        long orgB = createdId(call(HttpMethod.POST, "/api/v1/orgs", token, Map.of("name", "B公司" + s, "parentId", 1), 200));
        String plateA = "沪A" + s.substring(1);
        String plateA1 = "沪B" + s.substring(1);
        String plateB = "沪C" + s.substring(1);
        call(HttpMethod.POST, "/api/v1/vehicles", token, Map.of("plateNo", plateA, "plateColor", 2, "orgId", orgA), 200);
        call(HttpMethod.POST, "/api/v1/vehicles", token, Map.of("plateNo", plateA1, "plateColor", 2, "orgId", orgA1), 200);
        long vehicleB = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", plateB, "plateColor", 2, "orgId", orgB), 200));

        // A 公司的监控员（内置只读角色 2）
        String username = "watcher" + s;
        call(HttpMethod.POST, "/api/v1/users", token, Map.of("username", username, "displayName", "监控员",
                "password", "Passw0rd" + s, "orgId", orgA, "roleIds", List.of(2)), 200);
        String watcher = login(username, "Passw0rd" + s);

        JsonNode vehicles = call(HttpMethod.GET, "/api/v1/vehicles?keyword=" + s.substring(1) + "&size=100", watcher, null, 200);
        assertThat(plates(vehicles)).containsExactlyInAnyOrder(plateA, plateA1);
        JsonNode monitor = call(HttpMethod.GET, "/api/v1/monitor/vehicles?keyword=" + s.substring(1), watcher, null, 200);
        assertThat(plates(monitor)).containsExactlyInAnyOrder(plateA, plateA1);
        call(HttpMethod.GET, "/api/v1/vehicles/" + vehicleB, watcher, null, 403);
        JsonNode tree = call(HttpMethod.GET, "/api/v1/orgs/tree", watcher, null, 200);
        assertThat(tree.get("data")).hasSize(1);
        assertThat(tree.at("/data/0/name").asString()).isEqualTo("A公司" + s);
        assertThat(tree.at("/data/0/children/0/name").asString()).isEqualTo("A一队" + s);

        // 只读角色不能改数据
        call(HttpMethod.POST, "/api/v1/vehicles", watcher, Map.of("plateNo", "沪D" + s.substring(1), "plateColor", 2,
                "orgId", orgA), 403);
        // 管理员能看到全部三辆
        JsonNode all = call(HttpMethod.GET, "/api/v1/vehicles?keyword=" + s.substring(1), token, null, 200);
        assertThat(plates(all)).hasSize(3);
        // 有下级组织时不能删除
        call(HttpMethod.DELETE, "/api/v1/orgs/" + orgA, token, null, 409);
    }

    @Test
    void unauthenticatedRequestsAreRejectedWithApiResponse() throws Exception {
        JsonNode r = call(HttpMethod.GET, "/api/v1/vehicles", null, null, 401);
        assertThat(r.get("code").asInt()).isEqualTo(401);
        call(HttpMethod.GET, "/api/v1/vehicles", "not-a-jwt", null, 401);
        // 前端路由回退到页面（测试里没有打包前端，找不到页面就是 404，但不能是 401）
        assertThat(mvc.perform(get("/monitor"))
                .andReturn().getResponse().getStatus()).isNotEqualTo(401);
        call(HttpMethod.GET, "/actuator/health", null, null, 200);
        // 接口文档能生成（所有 record、多态请求体都能被 springdoc 解析）
        JsonNode docs = call(HttpMethod.GET, "/v3/api-docs/platform", null, null, 200);
        assertThat(docs.at("/components/securitySchemes/bearer-jwt/scheme").asString()).isEqualTo("bearer");
        assertThat(docs.get("paths").has("/api/v1/monitor/vehicles")).isTrue();
    }

    private static List<String> plates(JsonNode page) {
        return StreamSupport.stream(page.at("/data/items").spliterator(), false)
                .map(n -> n.get("plateNo").asString()).toList();
    }
}
