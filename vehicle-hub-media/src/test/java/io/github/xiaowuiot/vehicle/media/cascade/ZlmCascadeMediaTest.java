package io.github.xiaowuiot.vehicle.media.cascade;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.core.video.CascadeMedia;
import io.github.xiaowuiot.vehicle.media.forward.ForwardFormat;
import io.github.xiaowuiot.vehicle.media.forward.ForwardManager;
import io.github.xiaowuiot.vehicle.media.forward.ForwardRelay;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.IngestRoute;
import io.github.xiaowuiot.vehicle.media.stream.MediaEndpoint;
import io.github.xiaowuiot.vehicle.media.stream.Publisher;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSignaling;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 国标级联推流：共用一路 1078 流、钉住的持有不被巡检和「转发关闭」释放、拔光钉子后宽限期下发 0x9102、
 * 流断了通知上层、SSRC 冲突、TCP 被动。用真实的 {@link StreamManager} 和 {@link ForwardManager}，
 * 指令网关和 ZLMediaKit 接口是假的。
 */
class ZlmCascadeMediaTest {

    private static final String TERMINAL = "13800138000";
    private static final StreamId ID = StreamId.live(TERMINAL, 1);
    private static final Duration GRACE = Duration.ofSeconds(30);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T08:00:00Z"));
    private final FakeCommandGateway gateway = new FakeCommandGateway();
    private final AtomicReference<ForwardSettings> settings = new AtomicReference<>(settings(true, "hook-secret"));
    private final FakeZlm zlm = new FakeZlm();
    private final List<String> ended = new CopyOnWriteArrayList<>();
    private StreamManager streams;
    private ForwardRelay relay;
    private ForwardManager manager;
    private ZlmCascadeMedia media;

    @BeforeEach
    void setUp() {
        var endpoint = new MediaEndpoint("10.0.0.1", 0);
        endpoint.bound(7810, 0);
        var signaling = new StreamSignaling(() -> gateway, endpoint, ZoneId.of("Asia/Shanghai"), Duration.ofSeconds(10),
                Runnable::run);
        relay = new ForwardRelay(settings::get);
        streams = new StreamManager(signaling, clock, new StreamManager.Limits(GRACE, Duration.ofSeconds(20), 10, 10),
                List.of(relay));
        manager = new ForwardManager(streams, relay, zlm, settings::get, clock, Duration.ofSeconds(30));
        media = new ZlmCascadeMedia(manager, zlm, settings::get, () -> "10.0.0.5", clock, Duration.ofSeconds(8),
                Runnable::run);
    }

    @AfterEach
    void tearDown() {
        relay.close();
    }

    private static ForwardSettings settings(boolean enabled, String hookSecret) {
        return new ForwardSettings(enabled, "http://127.0.0.1:1", "api-secret", hookSecret, "", IpWhitelist.ANY,
                "http://10.0.0.1:8086", "live", "rtmp://127.0.0.1:9/{app}/{stream}", EnumSet.of(ForwardFormat.FLV),
                "", "", "", StreamType.SUB, false, GRACE, Duration.ofMinutes(60));
    }

    private CascadeMedia.SendSession start(String ssrc, CascadeMedia.Transport transport) {
        return media.start(new CascadeMedia.SendRequest(TERMINAL, 1, true, "10.0.0.9", 20000, ssrc, transport,
                "市局 / 通道1"), ended::add).join();
    }

    /** 终端推上来（不然推流超时流会被关掉） */
    private void publish() {
        assertThat(streams.claim(TERMINAL, 1, IngestRoute.SHARED, new Publisher() {
            @Override
            public String remoteAddress() {
                return "10.0.0.9:50000";
            }

            @Override
            public boolean sendAudio(int payloadType, byte[] payload) {
                return true;
            }

            @Override
            public void kick(String reason) {
            }
        })).isPresent();
    }

    private void tick(Duration d) {
        clock.advance(d);
        streams.sweep();
        sweep();
    }

    /** ForwardManager.sweep 是包内可见的，测试从别的包调 */
    private void sweep() {
        try {
            Method m = ForwardManager.class.getDeclaredMethod("sweep");
            m.setAccessible(true);
            m.invoke(manager);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void twoUpstreamsShareOneStreamAndTheTerminalStopsAfterTheLastOne() {
        CascadeMedia.SendSession a = start("0100000001", CascadeMedia.Transport.UDP);
        CascadeMedia.SendSession b = start("0100000002", CascadeMedia.Transport.TCP_CONNECT);
        publish();
        assertThat(a.localIp()).isEqualTo("10.0.0.5");
        assertThat(a.localPort()).isEqualTo(40001);
        assertThat(b.localPort()).isEqualTo(40002);
        // 一路 1078 流只开一次，子码流
        assertThat(gateway.commands(DeviceCommand.StartLive.class)).singleElement()
                .satisfies(s -> assertThat(s.streamType()).isEqualTo(1));
        assertThat(zlm.sends).containsExactly("live/13800138000_1 0100000001 10.0.0.9:20000 udp",
                "live/13800138000_1 0100000002 10.0.0.9:20000 tcp");
        assertThat(manager.holds()).singleElement().satisfies(h -> assertThat(h.pins()).isEqualTo(2));
        assertThat(media.sessions()).hasSize(2);

        // 钉着的持有：过了很久、转发关掉都不释放
        settings.set(settings(false, "hook-secret"));
        tick(Duration.ofMinutes(5));
        assertThat(manager.holding(ID)).isTrue();
        assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isEmpty();

        media.stop(a.id());
        assertThat(zlm.stops).containsExactly("live/13800138000_1 0100000001");
        assertThat(manager.holds()).singleElement().satisfies(h -> assertThat(h.pins()).isEqualTo(1));
        media.stop(b.id());
        assertThat(manager.holds()).singleElement().satisfies(h -> assertThat(h.pins()).isZero());
        // 钉子拔光：没人看，宽限期后停转推、下发 0x9102
        tick(GRACE.plusSeconds(1));
        assertThat(manager.holding(ID)).isFalse();
        assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isNotEmpty();
        assertThat(ended).isEmpty();
    }

    @Test
    void streamClosedNotifiesTheSender() {
        start("0100000001", CascadeMedia.Transport.UDP);
        streams.close(ID, CloseReason.PUBLISHER_GONE);
        sweep();
        assertThat(ended).containsExactly("视频流已关闭");
        assertThat(zlm.stops).containsExactly("live/13800138000_1 0100000001");
        assertThat(media.sessions()).isEmpty();
    }

    @Test
    void tcpListenUsesPassiveSender() {
        CascadeMedia.SendSession s = start("0100000001", CascadeMedia.Transport.TCP_LISTEN);
        assertThat(s.localPort()).isEqualTo(41000);
        assertThat(zlm.sends).containsExactly("live/13800138000_1 0100000001 passive");
    }

    @Test
    void sameSsrcOnTheSameStreamIsRejected() {
        start("0100000001", CascadeMedia.Transport.UDP);
        assertThatThrownBy(() -> start("0100000001", CascadeMedia.Transport.UDP))
                .isInstanceOf(CompletionException.class)
                .cause().isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(CommonError.CONFLICT));
    }

    @Test
    void failureReleasesThePin() {
        zlm.failSend = true;
        assertThatThrownBy(() -> start("0100000001", CascadeMedia.Transport.UDP))
                .isInstanceOf(CompletionException.class);
        assertThat(manager.holds()).singleElement().satisfies(h -> assertThat(h.pins()).isZero());
        assertThat(media.sessions()).isEmpty();
    }

    @Test
    void requiresZlmConfigured() {
        settings.set(settings(true, ""));
        assertThatThrownBy(() -> start("0100000001", CascadeMedia.Transport.UDP))
                .cause().isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(CommonError.UNAVAILABLE));
        assertThat(gateway.sent()).isEmpty();
    }

    static final class FakeZlm extends ZlmClient {
        final List<String> sends = new CopyOnWriteArrayList<>();
        final List<String> stops = new CopyOnWriteArrayList<>();
        volatile boolean failSend;

        FakeZlm() {
            super((tools.jackson.databind.json.JsonMapper) null);
        }

        @Override
        public Map<String, Integer> readers(String apiUrl, String secret, String app) {
            return Map.of();
        }

        @Override
        public boolean streamOnline(String apiUrl, String secret, String app, String stream) {
            return true;
        }

        @Override
        public int startSendRtp(String apiUrl, String secret, String app, String stream, String ssrc, String dstIp,
                                int dstPort, boolean udp) {
            if (failSend) {
                throw new BizException(CommonError.INTERNAL, "boom");
            }
            sends.add(app + "/" + stream + " " + ssrc + " " + dstIp + ":" + dstPort + " " + (udp ? "udp" : "tcp"));
            return 40000 + sends.size();
        }

        @Override
        public int startSendRtpPassive(String apiUrl, String secret, String app, String stream, String ssrc) {
            sends.add(app + "/" + stream + " " + ssrc + " passive");
            return 41000;
        }

        @Override
        public void stopSendRtp(String apiUrl, String secret, String app, String stream, String ssrc) {
            stops.add(app + "/" + stream + " " + ssrc);
        }
    }
}
