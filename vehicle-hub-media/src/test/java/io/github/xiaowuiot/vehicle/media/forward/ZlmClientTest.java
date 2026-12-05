package io.github.xiaowuiot.vehicle.media.forward;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.MediaError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 对着本机的假 ZLMediaKit 接口跑，响应体按官方文档的示例格式。 */
class ZlmClientTest {

    private HttpServer server;
    private String base;
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String body = "{}";
    private final ZlmClient client = new ZlmClient(JsonMapper.builder().build());

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/index/api/", exchange -> {
            queries.add(exchange.getRequestURI().getPath() + "?" + exchange.getRequestURI().getRawQuery());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsServerConfigAsFlatStrings() {
        body = """
                {"code":0,"data":[{"general.mediaServerId":"zlm-1","hook.enable":"1","rtmp.port":1935}]}""";

        Map<String, String> config = client.serverConfig(base, "s&cret");

        assertThat(config).containsEntry("general.mediaServerId", "zlm-1").containsEntry("hook.enable", "1")
                .containsEntry("rtmp.port", "1935");
        assertThat(queries).singleElement().isEqualTo("/index/api/getServerConfig?secret=s%26cret");
    }

    @Test
    void countsReadersPerStreamAcrossProtocols() {
        body = """
                {"code":0,"data":[
                  {"app":"live","stream":"13800138000_1","schema":"rtmp","readerCount":1,"totalReaderCount":3},
                  {"app":"live","stream":"13800138000_1","schema":"rtsp","readerCount":2,"totalReaderCount":3},
                  {"app":"live","stream":"13800138000_2","schema":"rtmp","readerCount":0,"totalReaderCount":0},
                  {"app":"live","stream":"old_1","schema":"rtmp","readerCount":2},
                  {"app":"live","stream":"old_1","schema":"hls","readerCount":1}
                ]}""";

        Map<String, Integer> readers = client.readers(base, "k", "live");

        assertThat(readers).containsEntry("13800138000_1", 3).containsEntry("13800138000_2", 0)
                .containsEntry("old_1", 3);
        assertThat(queries).singleElement().isEqualTo("/index/api/getMediaList?secret=k&app=live");
    }

    @Test
    void writesConfigAndReturnsTheChangedCount() {
        body = "{\"code\":0,\"changed\":2}";

        int changed = client.setServerConfig(base, "k", Map.of("hook.on_play", "http://vh:8086/x?secret=a&b"));

        assertThat(changed).isEqualTo(2);
        assertThat(queries).singleElement()
                .isEqualTo("/index/api/setServerConfig?secret=k&hook.on_play=http%3A%2F%2Fvh%3A8086%2Fx%3Fsecret%3Da%26b");
    }

    @Test
    void nonZeroCodeHttpErrorsAndGarbageAreReported() {
        body = "{\"code\":-100,\"msg\":\"Please login first\"}";
        assertThatThrownBy(() -> client.serverConfig(base, "bad"))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getError()).isEqualTo(MediaError.ZLM_FAILED);
                    assertThat(e.getMessage()).contains("-100").contains("Please login first");
                });

        status = 500;
        body = "{}";
        assertThatThrownBy(() -> client.serverConfig(base, "k")).isInstanceOf(BizException.class);

        status = 200;
        body = "<html>not json</html>";
        assertThatThrownBy(() -> client.serverConfig(base, "k")).isInstanceOf(BizException.class);
    }

    @Test
    void unreachableServerIsReportedNotThrownRaw() {
        server.stop(0);

        assertThatThrownBy(() -> client.readers(base, "k", "live"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(MediaError.ZLM_FAILED));
    }

    @Test
    void onlyPlainHttpBaseUrlsAreAccepted() {
        assertThat(ZlmClient.validateBase(" http://10.0.0.5:8099/ ")).isEqualTo("http://10.0.0.5:8099");
        assertThat(ZlmClient.validateBase("https://zlm.internal")).isEqualTo("https://zlm.internal");
        for (String bad : new String[]{"", "ftp://10.0.0.5", "file:///etc/passwd", "http://user:pw@10.0.0.5",
                "http://10.0.0.5/?secret=x", "10.0.0.5:8099", "http:///nohost"}) {
            assertThatThrownBy(() -> ZlmClient.validateBase(bad)).as(bad).isInstanceOf(BizException.class);
        }
    }
}
