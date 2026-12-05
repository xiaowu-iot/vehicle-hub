package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * 远程升级：上传（摘要校验）→ 建任务 → 下发 → 结果统计。
 */
class OtaIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private EventBus bus;

    private JsonNode upload(String token, byte[] data, String sha256, int status) throws Exception {
        var req = multipart("/api/v1/ota/packages")
                .file(new MockMultipartFile("file", "fw.bin", "application/octet-stream", data))
                .param("name", "固件").param("upgradeType", "0").param("makerId", "TEST").param("version", "1.2.3")
                .header("Authorization", "Bearer " + token);
        if (sha256 != null) {
            req.param("sha256", sha256);
        }
        MvcResult r = mvc.perform(req).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getResponse().getStatus()).as(text).isEqualTo(status);
        return json.readTree(text);
    }

    @Test
    void uploadCreateTaskAndFinish() throws Exception {
        String token = admin();
        String s = suffix();
        byte[] firmware = ("firmware-" + s).repeat(100).getBytes(StandardCharsets.UTF_8);
        assertThat(upload(token, firmware, "00".repeat(32), 400).at("/code").asInt()).isEqualTo(20602);
        long packageId = createdId(upload(token, firmware, UpgradeRunner.sha256(firmware), 200));

        long online = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "赣A" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long offline = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "赣B" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long unbound = createdId(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", "赣C" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        bind(token, online, "138" + s + "33");
        bind(token, offline, "139" + s + "33");

        long taskId = createdId(call(HttpMethod.POST, "/api/v1/ota/tasks", token, Map.of("name", "升级" + s,
                "packageId", packageId, "vehicleIds", List.of(online, offline, unbound), "concurrency", 2), 200));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode task = call(HttpMethod.GET, "/api/v1/ota/tasks/" + taskId, token, null, 200);
            assertThat(task.at("/data/status").asString()).isEqualTo("COMPLETED");
            assertThat(task.at("/data/progress/SUCCESS").asInt()).isEqualTo(1);
            assertThat(task.at("/data/progress/OFFLINE").asInt()).isEqualTo(1);
            assertThat(task.at("/data/progress/FAILED").asInt()).isEqualTo(1);
        });
        JsonNode failed = call(HttpMethod.GET, "/api/v1/ota/tasks/" + taskId + "/items?status=FAILED", token, null, 200);
        assertThat(failed.at("/data/items/0/error").asString()).contains("没有绑定终端");

        // 重试：离线的重新排队，没绑终端的保持失败
        JsonNode retried = call(HttpMethod.POST, "/api/v1/ota/tasks/" + taskId + "/retry", token, null, 200);
        assertThat(retried.at("/data").asInt()).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(call(HttpMethod.GET,
                "/api/v1/ota/tasks/" + taskId, token, null, 200).at("/data/status").asString()).isEqualTo("COMPLETED"));

        call(HttpMethod.DELETE, "/api/v1/ota/packages/" + packageId, token, null, 200);
    }

    @Test
    void upgradeByTerminalAndTrackResult() throws Exception {
        String token = admin();
        String s = suffix();
        byte[] firmware = ("fw-" + s).repeat(50).getBytes(StandardCharsets.UTF_8);
        long packageId = createdId(upload(token, firmware, null, 200));
        // 没绑车的在线终端、平台里没登记的终端
        String online = "138" + s + "44";
        String unknown = "137" + s + "44";
        call(HttpMethod.POST, "/api/v1/terminals", token, Map.of("terminalId", online, "orgId", 1), 200);

        call(HttpMethod.POST, "/api/v1/ota/tasks", token, Map.of("name", "单台", "packageId", packageId), 400);
        long taskId = createdId(call(HttpMethod.POST, "/api/v1/ota/tasks", token, Map.of("name", "单台" + s,
                "packageId", packageId, "terminalIds", List.of(online, unknown, " " + online + " ")), 200));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode task = call(HttpMethod.GET, "/api/v1/ota/tasks/" + taskId, token, null, 200);
            assertThat(task.at("/data/total").asInt()).isEqualTo(2);
            assertThat(task.at("/data/status").asString()).isEqualTo("COMPLETED");
            assertThat(task.at("/data/progress/SUCCESS").asInt()).isEqualTo(1);
            assertThat(task.at("/data/progress/FAILED").asInt()).isEqualTo(1);
        });

        // 终端写完固件后报 0x0108：明细从「已收到升级包」变成「升级成功」
        bus.publish(new HubEvent.CommandReplied(DeviceRef.unregistered(online), new CommandReply(online,
                UpgradeResultListener.UPGRADE_PACKAGE, UpgradeResultListener.UPGRADE_RESULT, CommandReply.Status.SUCCESS,
                Map.of("upgradeType", 0, "result", 0), Instant.now()), Instant.now()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            JsonNode items = call(HttpMethod.GET, "/api/v1/ota/terminals/" + online + "/items", token, null, 200);
            assertThat(items.at("/data/total").asInt()).isEqualTo(1);
            assertThat(items.at("/data/items/0/status").asString()).isEqualTo("UPGRADED");
            assertThat(items.at("/data/items/0/taskName").asString()).isEqualTo("单台" + s);
            assertThat(items.at("/data/items/0/version").asString()).isEqualTo("1.2.3");
        });
    }

    private void bind(String token, long vehicleId, String terminalId) throws Exception {
        long t = createdId(call(HttpMethod.POST, "/api/v1/terminals", token, Map.of("terminalId", terminalId,
                "orgId", 1), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + t + "/bind", token, Map.of("vehicleId", vehicleId), 200);
    }
}
