package io.github.xiaowuiot.vehicle.platform.setting;

import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 视频转发的设置项：存在系统设置里、保存时校验、不出现在通用设置列表、媒体模块通过 RuntimeSettings 读到。
 */
class ForwardSettingKeysIntegrationTest extends IntegrationTestSupport {

    @Autowired
    RuntimeSettings runtime;

    @AfterEach
    void restore() throws Exception {
        Map<String, String> reset = new HashMap<>();
        reset.put("media.forward.hook-secret", "");
        reset.put("media.forward.api-url", "");
        reset.put("media.forward.formats", "");
        call(HttpMethod.PUT, "/api/v1/settings", admin(), reset, 200);
    }

    @Test
    void savedValuesAreValidatedHiddenFromTheGenericListAndReadableByOtherModules() throws Exception {
        String admin = admin();
        assertThat(runtime.find("media.forward.hook-secret")).isEmpty();

        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("media.forward.hook-secret", "short"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("media.forward.api-url", "ftp://10.0.0.5"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("media.forward.formats", "FLV,MKV"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("media.forward.push-url", "rtmp://zlm/live"), 400);

        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of(
                "media.forward.hook-secret", "abcdefghijklmnop_0123",
                "media.forward.api-url", "http://10.0.0.5:8099",
                "media.forward.formats", "FLV,HLS,WEBRTC"), 200);

        assertThat(runtime.find("media.forward.hook-secret")).contains("abcdefghijklmnop_0123");
        assertThat(runtime.find("media.forward.formats")).contains("FLV,HLS,WEBRTC");
        assertThat(runtime.find("media.forward.app")).as("没改过的项让媒体模块用自己的默认值").isEmpty();
        assertThat(runtime.find("no.such.key")).isEmpty();

        JsonNode list = call(HttpMethod.GET, "/api/v1/settings", admin, null, 200).get("data");
        assertThat(StreamSupport.stream(list.spliterator(), false).map(i -> i.get("key").asString()))
                .contains("platform.name").noneMatch(k -> k.startsWith("media.forward."));
        JsonNode open = call(HttpMethod.GET, "/api/v1/settings/public", admin, null, 200).get("data");
        assertThat(open.has("media.forward.hook-secret")).isFalse();
    }
}
