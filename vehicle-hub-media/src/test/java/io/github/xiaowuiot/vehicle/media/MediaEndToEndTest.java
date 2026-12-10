package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.protocol.jt1078.media.AudioCodec;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.media.ingest.IngestServer;
import io.github.xiaowuiot.vehicle.media.play.PlayController;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import io.github.xiaowuiot.vehicle.media.support.Terminal1078;
import io.github.xiaowuiot.vehicle.media.talk.TalkWebSocketConfiguration;
import io.github.xiaowuiot.vehicle.media.video.VideoController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * 端到端：接口开流 → 终端（协议库编码的 1078 RTP 包）推 H.264 → 浏览器经 Web 端口拉 HTTP-FLV；以及对讲双向。
 * 真实的 Tomcat、Netty、TCP，只把指令网关换成假的。
 */
@SpringBootTest(classes = MediaEndToEndTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"vh.roles=media", "vh.media.port=0", "vh.public-host=127.0.0.1",
                "spring.threads.virtual.enabled=true"})
class MediaEndToEndTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({MediaConfiguration.class, PlayController.class, VideoController.class, TalkWebSocketConfiguration.class})
    static class App {
        @Bean
        FakeCommandGateway commandGateway() {
            return new FakeCommandGateway();
        }
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) throws IOException {
        Path dir = Files.createTempDirectory("vh-media-e2e");
        registry.add("vh.data-dir", dir::toString);
    }

    @LocalServerPort
    int port;
    @Autowired
    FakeCommandGateway gateway;
    @Autowired
    IngestServer ingest;
    @Autowired
    StreamManager streams;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void cleanUp() {
        streams.sessions().forEach(s -> streams.close(s.id(), CloseReason.STOPPED));
        gateway.clear();
    }

    @Test
    void pushedH264ArrivesAsHttpFlv() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Map<String, Object> view = post("/api/v1/video/live",
                    """
                    {"terminalId": "13800138000", "channel": 1, "streamType": "MAIN"}
                    """);
            assertThat(view).containsEntry("streamId", "13800138000-1-live").containsEntry("streaming", false);
            String url = (String) view.get("url");
            assertThat(url).startsWith("/media/live/13800138000-1-live.flv?token=");
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).singleElement().satisfies(c -> {
                assertThat(c.tcpPort()).isEqualTo(ingest.livePort());
                assertThat(c.host()).isEqualTo("127.0.0.1");
                assertThat(c.streamType()).isZero();
            });

            // 浏览器先连上等着（实际页面就是这样：拿到地址马上播放）
            HttpResponse<InputStream> flv = http.send(HttpRequest.newBuilder(uri(url)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(flv.statusCode()).isEqualTo(200);
            assertThat(flv.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("video/x-flv"));

            try (Socket terminal = new Socket("127.0.0.1", ingest.livePort());
                 DataInputStream in = new DataInputStream(flv.body())) {
                var t = new Terminal1078("013800138000", 1);
                terminal.getOutputStream().write(t.keyFrame(90_000, 4000));
                terminal.getOutputStream().write(t.interFrame(90_040, 800));

                byte[] header = in.readNBytes(13);
                assertThat(new String(header, 0, 3)).isEqualTo("FLV");
                assertThat(header[3]).isEqualTo((byte) 1);

                byte[] seq = readVideoTag(in);
                assertThat(seq[0]).as("关键帧 + AVC").isEqualTo((byte) 0x17);
                assertThat(seq[1]).as("AVC 序列头").isZero();

                byte[] key = readVideoTag(in);
                assertThat(key[0]).isEqualTo((byte) 0x17);
                assertThat(key[1]).as("NALU").isEqualTo((byte) 1);
                assertThat(key.length).as("IDR 跨了多个 1078 分包，重组后完整").isGreaterThan(4000);

                byte[] inter = readVideoTag(in);
                assertThat(inter[0]).as("非关键帧 + AVC").isEqualTo((byte) 0x27);

                Map<String, Object> status = streamStatus("13800138000-1-live");
                assertThat(status).containsEntry("publishing", true).containsEntry("viewers", 1)
                        .containsEntry("videoCodec", "H.264");

                // 还有人在看：停止观看只返回人数，不关流
                assertThat(delete("/api/v1/video/live/13800138000-1-live")).containsEntry("viewers", 1);
            }
        });
    }

    @Test
    void secondViewerSharesTheStream() throws Exception {
        String body = """
                {"terminalId": "13800138000", "channel": 2}
                """;
        post("/api/v1/video/live", body);
        Map<String, Object> second = post("/api/v1/video/live", body);

        assertThat(second).containsEntry("streamId", "13800138000-2-live");
        assertThat(gateway.commands(DeviceCommand.StartLive.class)).hasSize(1);
        assertThat((String) second.get("audioUrl")).startsWith("/media/live/13800138000-2-live.audio?token=");
    }

    @Test
    void ptzGoesToAnyLogicalChannel() throws Exception {
        // DVR 把 LAN 口的云台机映射到 5 号：跳号的通道也能控
        post("/api/v1/video/ptz", """
                {"terminalId": "13800138000", "channel": 5, "action": "LEFT", "speed": 60}
                """);
        post("/api/v1/video/ptz", """
                {"terminalId": "13800138000", "channel": 5, "action": "STOP"}
                """);
        assertThat(gateway.commands(DeviceCommand.ControlPtz.class)).containsExactly(
                new DeviceCommand.ControlPtz(5, DeviceCommand.PtzAction.LEFT, 60),
                new DeviceCommand.ControlPtz(5, DeviceCommand.PtzAction.STOP, 128));
    }

    @Test
    void playbackWithoutValidTokenIsForbidden() throws Exception {
        post("/api/v1/video/live", """
                {"terminalId": "13800138000", "channel": 3}
                """);
        var resp = http.send(HttpRequest.newBuilder(uri("/media/live/13800138000-3-live.flv?token=forged")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(resp.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(resp.body()).get("code").asInt()).isEqualTo(MediaError.TOKEN_INVALID.code());
    }

    @Test
    void talkCarriesVoiceBothWays() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Map<String, Object> view = post("/api/v1/video/talk", """
                    {"terminalId": "13900139000"}
                    """);
            assertThat(view).containsEntry("streamId", "13900139000-36-live");
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).singleElement()
                    .satisfies(c -> assertThat(c.dataType()).as("双向对讲").isEqualTo(2));

            try (Socket terminal = new Socket("127.0.0.1", ingest.livePort())) {
                var t = new Terminal1078("013900139000", 36);
                short[] tone = new short[320];
                for (int i = 0; i < tone.length; i++) {
                    tone[i] = (short) (Math.sin(i / 5.0) * 6000);
                }
                // 一个包就能开始：首包单独到达时协议库也能认出 SIM 卡号长度
                terminal.getOutputStream().write(t.audio(Jt1078Packet.PT_G711A, 1000, AudioCodec.pcmToAlaw(tone)));
                awaitPublishing(StreamId.parse("13900139000-36-live"));

                BlockingQueue<byte[]> fromServer = new LinkedBlockingQueue<>();
                WebSocket ws = http.newWebSocketBuilder()
                        .buildAsync(URI.create("ws://127.0.0.1:" + port + view.get("url")), new Collector(fromServer))
                        .get(5, TimeUnit.SECONDS);

                // 浏览器 → 终端：100ms 的 PCM，凑够两帧 40ms 发出去，剩下的等下一段
                ws.sendBinary(ByteBuffer.wrap(new byte[1600]), true).get(5, TimeUnit.SECONDS);
                DataInputStream down = new DataInputStream(terminal.getInputStream());
                for (int i = 0; i < 2; i++) {
                    byte[] head = down.readNBytes(26);
                    assertThat(head[5] & 0x7F).as("跟终端上行一样用 G.711A").isEqualTo(Jt1078Packet.PT_G711A);
                    assertThat(head[14]).isEqualTo((byte) 36);
                    int length = ((head[24] & 0xFF) << 8) | (head[25] & 0xFF);
                    byte[] body = down.readNBytes(length);
                    assertThat(body).hasSize(324).startsWith(0, 1, 160, 0);
                }

                // 终端 → 浏览器：解码后的 PCM 分块
                terminal.getOutputStream().write(t.audio(Jt1078Packet.PT_G711A, 1040, AudioCodec.pcmToAlaw(tone)));
                byte[] chunk = fromServer.poll(5, TimeUnit.SECONDS);
                assertThat(chunk).isNotNull();
                assertThat(chunk[0]).as("PCM").isEqualTo((byte) 1);
                assertThat(((chunk[1] & 0xFF) << 16) | ((chunk[2] & 0xFF) << 8) | (chunk[3] & 0xFF)).isEqualTo(640);

                assertThat(streamStatus("13900139000-36-live")).containsEntry("viewers", 1);
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
            }
        });
    }

    @Test
    void talkWithPlayTokenIsRefused() throws Exception {
        Map<String, Object> view = post("/api/v1/video/live", """
                {"terminalId": "13800138000", "channel": 4}
                """);
        String token = (String) view.get("token");

        var failure = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/media/talk/13800138000-4-live?token=" + token),
                        new Collector(new LinkedBlockingQueue<>()));

        assertThat(failure).failsWithin(5, TimeUnit.SECONDS);
    }

    // ---------------- 工具 ----------------

    /** 读一个 FLV 标签，跳过非视频标签，返回标签数据。 */
    private static byte[] readVideoTag(DataInputStream in) throws IOException {
        while (true) {
            int type = in.readUnsignedByte();
            int size = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
            in.skipNBytes(7);
            byte[] data = in.readNBytes(size);
            assertThat(in.readInt()).as("PreviousTagSize").isEqualTo(11 + size);
            if (type == 9) {
                return data;
            }
        }
    }

    private void awaitPublishing(StreamId id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (streams.find(id).map(s -> s.publishing()).orElse(false)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("终端没有推上来：" + id);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> streamStatus(String streamId) throws Exception {
        var resp = http.send(HttpRequest.newBuilder(uri("/api/v1/video/streams")).build(),
                HttpResponse.BodyHandlers.ofString());
        List<Map<String, Object>> list = (List<Map<String, Object>>) JSON.readValue(resp.body(), Map.class).get("data");
        return list.stream().filter(m -> streamId.equals(m.get("streamId"))).findFirst().orElseThrow();
    }

    private Map<String, Object> post(String path, String json) throws Exception {
        var resp = http.send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return data(resp.body());
    }

    private Map<String, Object> delete(String path) throws Exception {
        var resp = http.send(HttpRequest.newBuilder(uri(path)).DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return data(resp.body());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(String body) {
        Map<String, Object> root = JSON.readValue(body, Map.class);
        assertThat(root).as(body).containsEntry("code", 0);
        return (Map<String, Object>) root.get("data");
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    /** 收 WebSocket 二进制消息（可能分片，拼成整条）。 */
    private record Collector(BlockingQueue<byte[]> queue, java.io.ByteArrayOutputStream partial)
            implements WebSocket.Listener {
        Collector(BlockingQueue<byte[]> queue) {
            this(queue, new java.io.ByteArrayOutputStream());
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            byte[] b = new byte[data.remaining()];
            data.get(b);
            partial.writeBytes(b);
            if (last) {
                queue.add(partial.toByteArray());
                partial.reset();
            }
            ws.request(1);
            return null;
        }
    }
}
