package io.github.xiaowuiot.vehicle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 整机冒烟测试：全部角色一起装配（所有 TCP 端口用随机端口），能启动、能登录、权限点齐全、各模块接口都挂上了。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "vh.platform.security.bootstrap-admin-password=Smoke-Test-123",
        "vh.access.jt808.port=0",
        "vh.access.adas.port=0",
        "vh.access.gb32960.port=0",
        "vh.access.hj1239.port=0",
        "vh.access.hj1322.port=0",
        "vh.access.gb28181.port=0",
        "vh.media.port=0",
        "logging.file.name="
})
class VehicleHubApplicationTest {

    @TempDir
    static Path dataDir;

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("vh.data-dir", () -> dataDir.toString());
    }

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void bootsLogsInAndExposesEveryModule() throws Exception {
        assertThat(get("/actuator/health", null).body()).contains("\"UP\"");

        HttpResponse<String> login = http.send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"admin\",\"password\":\"Smoke-Test-123\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        Matcher m = Pattern.compile("\"accessToken\":\"([^\"]+)\"").matcher(login.body());
        assertThat(m.find()).isTrue();
        String token = m.group(1);

        String me = get("/api/v1/auth/me", token).body();
        for (String permission : new String[]{"monitor:view", "video:live", "push:manage", "jt809:manage", "ai:use",
                "openapi:manage"}) {
            assertThat(me).contains(permission);
        }

        // 每个模块挑一个接口，确认装配成功（AI 默认关闭，状态接口仍可用）
        for (String path : new String[]{"/api/v1/monitor/summary", "/api/v1/alarms?page=1&size=1",
                "/api/v1/video/streams", "/api/v1/video/forward/settings", "/api/v1/push/targets",
                "/api/v1/jt809/links", "/api/v1/ai/status"}) {
            HttpResponse<String> r = get(path, token);
            assertThat(r.statusCode()).as(path).isEqualTo(200);
            assertThat(r.body()).as(path).contains("\"code\":0");
        }

        assertThat(get("/api/v1/monitor/summary", null).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).GET();
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
