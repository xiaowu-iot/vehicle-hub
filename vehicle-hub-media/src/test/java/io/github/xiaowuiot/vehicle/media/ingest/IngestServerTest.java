package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.protocol.jt1078.media.AudioCodec;
import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.MediaEndpoint;
import io.github.xiaowuiot.vehicle.media.stream.PlaybackPace;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.github.xiaowuiot.vehicle.media.stream.StreamSignaling;
import io.github.xiaowuiot.vehicle.media.stream.StreamSpec;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import io.github.xiaowuiot.vehicle.media.support.Terminal1078;
import io.netty.buffer.ByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 收流服务：推流鉴权、帧重组后交给 MediaStream、对讲下行从推流连接写回终端。真实 Netty、真实 TCP。
 */
class IngestServerTest {

    private final FakeCommandGateway gateway = new FakeCommandGateway();
    private StreamManager manager;
    private IngestServer server;

    @BeforeEach
    void start() throws Exception {
        var endpoint = new MediaEndpoint("127.0.0.1", 0);
        var signaling = new StreamSignaling(() -> gateway, endpoint, ZoneId.of("Asia/Shanghai"), Duration.ofSeconds(5),
                Runnable::run);
        manager = new StreamManager(signaling, Clock.systemUTC(),
                new StreamManager.Limits(Duration.ofSeconds(30), Duration.ofSeconds(20), 10, 10), List.of());
        server = new IngestServer(manager, endpoint,
                new IngestServer.Settings("127.0.0.1", 0, 0, 0, Duration.ofSeconds(30)));
        server.start();
        assertThat(endpoint.livePort()).isEqualTo(server.livePort()).isPositive();
    }

    @AfterEach
    void stop() {
        manager.shutdown();
        server.stop();
    }

    @Test
    void unrequestedPushIsDisconnected() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            socket.setSoTimeout(5000);
            // 多包：SIM 卡号长度自动识别要看到下一个包头
            socket.getOutputStream().write(new Terminal1078("013800138000", 1).keyFrame(1000, 2000));

            assertThat(socket.getInputStream().read()).as("服务端断开连接").isEqualTo(-1);
        }
    }

    @Test
    void requestedPushIsAcceptedAndFramesReachViewers() throws Exception {
        StreamId id = manager.open(new StreamSpec.Live("13800138000", 1, StreamType.MAIN, true)).session().id();
        var viewer = new TagCollector(2);
        manager.attachViewer(id, viewer);

        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            var terminal = new Terminal1078("013800138000", 1);
            socket.getOutputStream().write(terminal.keyFrame(1000, 3000));
            socket.getOutputStream().write(terminal.interFrame(1040, 500));

            assertThat(viewer.await()).isTrue();
            StreamSession s = manager.find(id).orElseThrow();
            assertThat(s.publishing()).isTrue();
            assertThat(s.media().isPublishing()).as("推流状态同步给协议库的 MediaStream").isTrue();
            assertThat(s.media().frames()).isEqualTo(2);
            assertThat(s.media().payload()).isEqualTo("H.264");
            assertThat(server.bytesIn()).isGreaterThan(3500);
            // 标签：FLV 头、序列头、关键帧、P 帧
            assertThat(viewer.tagTypes).startsWith("FLV", "seq", "key");
        }
    }

    @Test
    void otherChannelOnSameConnectionIsDroppedButConnectionStays() throws Exception {
        StreamId id = manager.open(new StreamSpec.Live("13800138000", 1, StreamType.MAIN, true)).session().id();
        var viewer = new TagCollector(1);
        manager.attachViewer(id, viewer);

        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            socket.setSoTimeout(300);
            socket.getOutputStream().write(new Terminal1078("013800138000", 1).keyFrame(1000, 200));
            socket.getOutputStream().write(new Terminal1078("013800138000", 2).keyFrame(1000, 200));
            assertThat(viewer.await()).isTrue();
            try {
                assertThat(socket.getInputStream().read()).isNotEqualTo(-1);
            } catch (SocketTimeoutException expected) {
                // 连接还在：没有被断开
            }
        }
    }

    @Test
    void closingOneChannelKeepsOtherChannelsOnTheSameConnection() throws Exception {
        StreamId first = manager.open(new StreamSpec.Live("13800138000", 1, StreamType.MAIN, true)).session().id();
        StreamId second = manager.open(new StreamSpec.Live("13800138000", 2, StreamType.MAIN, true)).session().id();
        manager.attachViewer(first, new TagCollector(1));
        var secondViewer = new TagCollector(2);
        manager.attachViewer(second, secondViewer);

        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            socket.setSoTimeout(300);
            var ch1 = new Terminal1078("013800138000", 1);
            var ch2 = new Terminal1078("013800138000", 2);
            socket.getOutputStream().write(ch1.keyFrame(1000, 200));
            socket.getOutputStream().write(ch2.keyFrame(1000, 200));
            awaitPublishing(first);
            awaitPublishing(second);

            // 通道 1 被关掉：只踢掉这个通道，不能把整条连接断开
            manager.close(first, CloseReason.STOPPED);
            Thread.sleep(100);
            socket.getOutputStream().write(ch1.interFrame(1040, 100));
            socket.getOutputStream().write(ch2.interFrame(1040, 100));

            assertThat(secondViewer.await()).as("通道 2 的画面照常到达").isTrue();
            assertThat(manager.find(second).orElseThrow().publishing()).isTrue();
            try {
                assertThat(socket.getInputStream().read()).isNotEqualTo(-1);
            } catch (SocketTimeoutException expected) {
                // 连接还在
            }
        }
    }

    @Test
    void talkAudioGoesBackOverThePushConnection() throws Exception {
        StreamId id = manager.open(new StreamSpec.Talk("13800138000", 36)).session().id();
        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            socket.setSoTimeout(5000);
            var terminal = new Terminal1078("013800138000", 36);
            // 只发一个包：首包单独到达时协议库也能认出 SIM 卡号长度，不用等下一个包头
            socket.getOutputStream().write(terminal.audio(Jt1078Packet.PT_G711A, 1000, new byte[160]));
            StreamSession s = awaitPublishing(id);

            byte[] alaw = AudioCodec.pcmToAlaw(new short[320]);
            assertThat(s.publisher().orElseThrow().sendAudio(Jt1078Packet.PT_G711A, alaw)).isTrue();

            InputStream in = socket.getInputStream();
            byte[] head = in.readNBytes(26);
            assertThat(head).startsWith(0x30, 0x31, 0x63, 0x64);
            assertThat(head[5] & 0x7F).isEqualTo(Jt1078Packet.PT_G711A);
            assertThat(head[14]).as("通道").isEqualTo((byte) 36);
            assertThat(head[15] >> 4).as("数据类型：音频").isEqualTo(Jt1078Packet.TYPE_AUDIO);
            int bodyLength = ((head[24] & 0xFF) << 8) | (head[25] & 0xFF);
            assertThat(bodyLength).isEqualTo(320);
        }
    }

    /** 5 秒录像一次推完（约 64 KB，一次就能读进来）：画面按录像时间到，暂停时不走，最后一帧都不少。 */
    @Test
    void playbackPushedAtOnceIsDeliveredAtRecordedSpeed() throws Exception {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        StreamId id = manager.open(new StreamSpec.Playback("13800138000", 1, 0, 0, 0, 0, 0, start,
                start.plusSeconds(5))).session().id();
        var viewer = new TagCollector(125);
        manager.attachViewer(id, viewer);

        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            var terminal = new Terminal1078("013800138000", 1);
            var all = new ByteArrayOutputStream();
            for (int i = 0; i < 125; i++) {
                all.writeBytes(i % 25 == 0 ? terminal.keyFrame(1000 + i * 40, 1500) : terminal.interFrame(1000 + i * 40, 400));
            }
            long from = System.nanoTime();
            socket.getOutputStream().write(all.toByteArray());
            socket.shutdownOutput();

            StreamSession s = awaitPublishing(id);
            Thread.sleep(1000);
            assertThat(s.media().frames()).as("1 秒左右只到 1 秒多的画面").isBetween(15L, 60L);

            s.publisher().orElseThrow().pace(PlaybackPace.PAUSED);
            Thread.sleep(200);
            long atPause = s.media().frames();
            Thread.sleep(1000);
            assertThat(s.media().frames()).as("暂停时不走").isEqualTo(atPause);
            s.publisher().orElseThrow().pace(PlaybackPace.NORMAL);

            assertThat(viewer.frames.await(10, TimeUnit.SECONDS)).as("连接已经断开也要放完").isTrue();
            assertThat(Duration.ofNanos(System.nanoTime() - from)).isBetween(Duration.ofMillis(4500), Duration.ofMillis(9000));
        }
    }

    @Test
    void livePushIsNotPaced() throws Exception {
        StreamId id = manager.open(new StreamSpec.Live("13800138000", 1, StreamType.MAIN, true)).session().id();
        var viewer = new TagCollector(250);
        manager.attachViewer(id, viewer);
        try (Socket socket = new Socket("127.0.0.1", server.livePort())) {
            var terminal = new Terminal1078("013800138000", 1);
            for (int i = 0; i < 250; i++) {
                socket.getOutputStream().write(i == 0 ? terminal.keyFrame(1000, 1500) : terminal.interFrame(1000 + i * 40, 400));
            }
            assertThat(viewer.frames.await(3, TimeUnit.SECONDS)).as("10 秒的画面马上到").isTrue();
        }
    }

    private StreamSession awaitPublishing(StreamId id) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            var s = manager.find(id);
            if (s.isPresent() && s.get().publishing()) {
                return s.get();
            }
            Thread.sleep(20);
        }
        throw new AssertionError("终端没有推上来");
    }

    /** 记下收到的 FLV 块的类型。 */
    static final class TagCollector implements MediaStream.Subscriber {
        final List<String> tagTypes = new CopyOnWriteArrayList<>();
        private final CountDownLatch frames;

        TagCollector(int videoFrames) {
            this.frames = new CountDownLatch(videoFrames);
        }

        @Override
        public boolean write(ByteBuf data) {
            try {
                int first = data.getUnsignedByte(data.readerIndex());
                if (first == 'F') {
                    tagTypes.add("FLV");
                } else if (first == 9) {
                    boolean seq = data.getUnsignedByte(data.readerIndex() + 12) == 0;
                    boolean key = (data.getUnsignedByte(data.readerIndex() + 11) >> 4) == 1;
                    tagTypes.add(seq ? "seq" : key ? "key" : "inter");
                    if (!seq) {
                        frames.countDown();
                    }
                }
                return true;
            } finally {
                data.release();
            }
        }

        boolean await() throws InterruptedException {
            return frames.await(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
        }

        @Override
        public String id() {
            return "collector";
        }
    }
}
