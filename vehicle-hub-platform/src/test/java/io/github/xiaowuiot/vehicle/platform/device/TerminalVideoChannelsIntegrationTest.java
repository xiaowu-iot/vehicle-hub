package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 终端视频通道数：终端自己配的优先，没配按终端型号，型号也没配（或配 0）就是空。
 */
class TerminalVideoChannelsIntegrationTest extends IntegrationTestSupport {

    @Test
    void ownChannelsOverrideModelChannels() throws Exception {
        String admin = admin();
        String s = suffix();
        long model = createdId(call(HttpMethod.POST, "/api/v1/terminal-models", admin,
                Map.of("maker", "VID" + s, "model", "MDVR-8", "videoChannels", 8), 200));
        long noVideoModel = createdId(call(HttpMethod.POST, "/api/v1/terminal-models", admin,
                Map.of("maker", "VID" + s, "model", "GPS-1"), 200));
        String terminalId = "137" + s + "01";
        long id = createdId(call(HttpMethod.POST, "/api/v1/terminals", admin,
                Map.of("terminalId", terminalId, "orgId", 1, "modelId", model), 200));

        // 没配 → 按型号 8 路
        JsonNode v = get(admin, id);
        assertThat(v.path("videoChannels").isNull()).isTrue();
        assertThat(v.path("resolvedVideoChannels").asInt()).isEqualTo(8);

        // 终端自己配 4 路 → 覆盖型号
        update(admin, id, terminalId, model, 4);
        v = get(admin, id);
        assertThat(v.path("videoChannels").asInt()).isEqualTo(4);
        assertThat(v.path("resolvedVideoChannels").asInt()).isEqualTo(4);

        // 配 0 表示没有视频，也覆盖型号
        update(admin, id, terminalId, model, 0);
        assertThat(get(admin, id).path("resolvedVideoChannels").asInt()).isZero();

        // 清空且型号没配通道 → 空
        update(admin, id, terminalId, noVideoModel, null);
        v = get(admin, id);
        assertThat(v.path("videoChannels").isNull()).isTrue();
        assertThat(v.path("resolvedVideoChannels").isNull()).isTrue();

        // 超出范围被拒
        call(HttpMethod.PUT, "/api/v1/terminals/" + id, admin,
                Map.of("terminalId", terminalId, "orgId", 1, "videoChannels", 65), 400);
    }

    private JsonNode get(String admin, long id) throws Exception {
        return call(HttpMethod.GET, "/api/v1/terminals/" + id, admin, null, 200).path("data");
    }

    private void update(String admin, long id, String terminalId, long modelId, Integer channels) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("terminalId", terminalId, "orgId", 1, "modelId", modelId));
        body.put("videoChannels", channels);
        call(HttpMethod.PUT, "/api/v1/terminals/" + id, admin, body, 200);
    }
}
