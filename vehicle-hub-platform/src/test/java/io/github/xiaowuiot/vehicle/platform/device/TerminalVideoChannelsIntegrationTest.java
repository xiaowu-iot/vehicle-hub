package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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

    @Test
    void channelListAllowsSkippedNumbersAndPtz() throws Exception {
        String admin = admin();
        String s = suffix();
        // 型号上配列表：1、2、6（6 号带云台）
        long model = createdId(call(HttpMethod.POST, "/api/v1/terminal-models", admin,
                Map.of("maker", "VLS" + s, "model", "DVR-4", "videoChannelList",
                        List.of(Map.of("no", 1), Map.of("no", 2), Map.of("no", 6, "ptz", true))), 200));
        JsonNode created = null;
        for (JsonNode n : call(HttpMethod.GET, "/api/v1/terminal-models", admin, null, 200).path("data")) {
            if (n.path("id").asLong() == model) {
                created = n;
            }
        }
        assertThat(created).isNotNull();
        assertThat(created.path("videoChannels").asInt()).isEqualTo(3);
        assertThat(nos(created.path("videoChannelList"))).containsExactly(1, 2, 6);

        String terminalId = "138" + s + "01";
        long id = createdId(call(HttpMethod.POST, "/api/v1/terminals", admin,
                Map.of("terminalId", terminalId, "orgId", 1, "modelId", model), 200));
        JsonNode v = get(admin, id);
        assertThat(v.path("videoChannelList").isNull()).isTrue();
        assertThat(nos(v.path("resolvedChannels"))).containsExactly(1, 2, 6);
        assertThat(v.path("resolvedChannels").get(2).path("ptz").asBoolean()).isTrue();

        // 终端自己配 1、2、3、5（5 号云台），乱序、重复也按通道号整理
        Map<String, Object> body = new HashMap<>(Map.of("terminalId", terminalId, "orgId", 1, "modelId", model,
                "videoChannelList", List.of(Map.of("no", 5, "ptz", true), Map.of("no", 1), Map.of("no", 3),
                        Map.of("no", 2), Map.of("no", 1))));
        call(HttpMethod.PUT, "/api/v1/terminals/" + id, admin, body, 200);
        v = get(admin, id);
        assertThat(nos(v.path("videoChannelList"))).containsExactly(1, 2, 3, 5);
        assertThat(nos(v.path("resolvedChannels"))).containsExactly(1, 2, 3, 5);
        assertThat(v.path("resolvedChannels").get(3).path("ptz").asBoolean()).isTrue();
        assertThat(v.path("resolvedVideoChannels").asInt()).isEqualTo(4);
        assertThat(v.path("videoChannels").asInt()).isEqualTo(4);

        // 只配了数量的老数据按 1~N
        update(admin, id, terminalId, model, 2);
        assertThat(nos(get(admin, id).path("resolvedChannels"))).containsExactly(1, 2);

        // 空列表表示没有视频
        body.put("videoChannelList", List.of());
        call(HttpMethod.PUT, "/api/v1/terminals/" + id, admin, body, 200);
        v = get(admin, id);
        assertThat(v.path("resolvedChannels").isEmpty()).isTrue();
        assertThat(v.path("resolvedVideoChannels").asInt()).isZero();

        // 通道号超出范围被拒
        body.put("videoChannelList", List.of(Map.of("no", 0)));
        call(HttpMethod.PUT, "/api/v1/terminals/" + id, admin, body, 400);
    }

    private static List<Integer> nos(JsonNode list) {
        List<Integer> out = new ArrayList<>();
        list.forEach(n -> out.add(n.path("no").asInt()));
        return out;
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
