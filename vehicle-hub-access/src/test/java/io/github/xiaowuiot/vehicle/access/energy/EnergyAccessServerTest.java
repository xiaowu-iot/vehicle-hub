package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.gb32960.Gb32960;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.GbFrameDecoder;
import io.github.xiaowuiot.protocol.gb32960.Hj1239;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceDisconnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.EnergyReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RawFrameReceived;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 32960 / HJ 1239 接入：协议库的 Gb32960Server 流水线（经 {@code initPipeline} 装到 EmbeddedChannel 上）
 * + 本模块的帧旁路和事件转换。报文都用协议库编码。
 */
class EnergyAccessServerTest {

    private static final String VIN = "LSVAU2180N2123456";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Instant NOW = Instant.parse("2026-12-04T02:00:00Z");
    private static final LocalDateTime BEIJING = LocalDateTime.of(2026, 12, 4, 9, 30);
    private static final String ICCID = "89860000000000000001";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CapturingBus bus = new CapturingBus();
    private final SessionManager sessions = new SessionManager();
    private final LocalSessionRegistry registry = new LocalSessionRegistry(sessions, "0");
    private final AccessMetrics metrics = new AccessMetrics(null);
    private final InMemoryRawMessageLog rawLog = new InMemoryRawMessageLog(20, 100, 1024, null, clock);
    private final DeviceResolver resolver = new DeviceResolver(DeviceDirectory.NONE);
    private final SessionEventPublisher sessionEvents =
            new SessionEventPublisher(bus, resolver, registry, metrics, clock);

    {
        sessions.addListener(sessionEvents);
    }

    @Test
    void gb32960LoginHeartbeatTimeSyncRealtimeLogout() {
        EmbeddedChannel ch = connect(EnergyDialect.GB32960);

        GbFrame loginReply = request(ch, new GbFrame(Gb32960.LOGIN, GbFrame.CMD, VIN, GbFrame.PLAIN,
                Gb32960.Login.encode(BEIJING, 7, ICCID)));
        assertThat(loginReply.response).isEqualTo(GbFrame.OK);
        assertThat(bus.of(DeviceConnected.class)).singleElement().satisfies(e -> {
            assertThat(e.device().terminalId()).isEqualTo(VIN);
            assertThat(e.session().protocol()).isEqualTo(Protocol.GB32960);
        });
        assertThat(bus.of(EnergyReported.class)).singleElement().satisfies(e -> {
            assertThat(e.command()).isEqualTo(Gb32960.LOGIN);
            assertThat(e.data()).containsEntry("iccid", ICCID).containsEntry("serial", 7);
        });
        assertThat(registry.isOnline(VIN)).isTrue();

        assertThat(request(ch, new GbFrame(Gb32960.HEARTBEAT, GbFrame.CMD, VIN, GbFrame.PLAIN, Gb32960.heartbeat()))
                .response).isEqualTo(GbFrame.OK);
        GbFrame timeReply = request(ch, new GbFrame(Gb32960.TIME_SYNC, GbFrame.CMD, VIN, GbFrame.PLAIN,
                Gb32960.TimeSync.request()));
        assertThat(Gb32960.TimeSync.decode(timeReply.data)).as("校时带平台的北京时间")
                .isEqualTo(LocalDateTime.ofInstant(NOW, ZONE));

        Gb32960.Realtime r = realtime();
        ch.writeInbound(wire(new GbFrame(Gb32960.REALTIME, GbFrame.CMD, VIN, GbFrame.PLAIN, r.encode())));
        assertThat(ch.<Object>readOutbound()).as("实时数据不应答").isNull();
        assertThat(bus.of(EnergyReported.class)).last().satisfies(e -> {
            assertThat(e.command()).isEqualTo(Gb32960.REALTIME);
            assertThat(e.collectedAt()).isEqualTo(BEIJING.atZone(ZONE).toInstant());
        });
        assertThat(bus.of(LocationReported.class)).singleElement()
                .satisfies(e -> assertThat(e.position().lat()).isEqualTo(22.54));
        assertThat(bus.of(RawFrameReceived.class)).hasSize(4);

        GbFrame logoutReply = request(ch, new GbFrame(Gb32960.LOGOUT, GbFrame.CMD, VIN, GbFrame.PLAIN,
                Gb32960.Logout.encode(BEIJING, 7)));
        assertThat(logoutReply.response).isEqualTo(GbFrame.OK);
        assertThat(bus.of(DeviceDisconnected.class)).singleElement()
                .satisfies(e -> assertThat(e.reason()).isEqualTo("车辆登出"));
        assertThat(registry.isOnline(VIN)).isFalse();
        assertThat(bus.of(EnergyReported.class)).last()
                .satisfies(e -> assertThat(e.data()).containsEntry("serial", 7));

        List<RawMessageLog.RawMessage> raw = rawLog.recent(VIN, 20);
        assertThat(raw).filteredOn(m -> m.direction() == RawMessageLog.Direction.UP).hasSize(5);
        assertThat(raw).filteredOn(m -> m.direction() == RawMessageLog.Direction.DOWN).hasSize(4)
                .allSatisfy(m -> assertThat(m.hex()).startsWith("2323"));
        assertThat(metrics.messages(AccessProtocol.GB32960, RawMessageLog.Direction.UP)).isEqualTo(5);
        assertThat(metrics.messages(AccessProtocol.GB32960, RawMessageLog.Direction.DOWN)).isEqualTo(4);
    }

    @Test
    void vehicleThatSkipsLoginStillGetsSessionAndEvents() {
        EmbeddedChannel ch = connect(EnergyDialect.GB32960);
        byte[] data = realtime().encode();

        ch.writeInbound(wire(new GbFrame(Gb32960.REALTIME, GbFrame.CMD, VIN, GbFrame.PLAIN, data)));
        ch.writeInbound(wire(new GbFrame(Gb32960.REISSUE, GbFrame.CMD, VIN, GbFrame.PLAIN, data)));

        assertThat(registry.isOnline(VIN)).isTrue();
        assertThat(bus.of(DeviceConnected.class)).as("上线事件只发一次").hasSize(1);
        assertThat(bus.of(EnergyReported.class)).extracting(EnergyReported::command)
                .containsExactly(Gb32960.REALTIME, Gb32960.REISSUE);
        assertThat(bus.of(LocationReported.class)).extracting(LocationReported::replay).containsExactly(false, true);
    }

    @Test
    void frameWithoutVinIsDroppedSilently() {
        EmbeddedChannel ch = connect(EnergyDialect.GB32960);

        ch.writeInbound(wire(new GbFrame(Gb32960.LOGIN, GbFrame.CMD, "", GbFrame.PLAIN,
                Gb32960.Login.encode(BEIJING, 1, ICCID))));

        assertThat(ch.<Object>readOutbound()).isNull();
        assertThat(bus.events).isEmpty();
        assertThat(sessions.size()).isZero();
        assertThat(metrics.messages(AccessProtocol.GB32960, RawMessageLog.Direction.UP)).isEqualTo(1);
    }

    @Test
    void vinEqualToAnOnline808TerminalCannotKickItOffline() {
        String phone = "13800138000";
        EmbeddedChannel terminal808 = new EmbeddedChannel();
        sessions.register(phone, AccessProtocol.JT808.sessionName(), terminal808);
        EmbeddedChannel attacker = connect(EnergyDialect.GB32960);

        attacker.writeInbound(wire(new GbFrame(Gb32960.LOGIN, GbFrame.CMD, phone, GbFrame.PLAIN,
                Gb32960.Login.encode(BEIJING, 1, ICCID))));
        attacker.writeInbound(wire(new GbFrame(Gb32960.REALTIME, GbFrame.CMD, phone, GbFrame.PLAIN, realtime().encode())));

        assertThat(terminal808.isActive()).as("808 终端的连接没有被关掉").isTrue();
        assertThat(sessions.get(phone).getProtocol()).isEqualTo(AccessProtocol.JT808.sessionName());
        assertThat(attacker.<Object>readOutbound()).as("不回登入应答").isNull();
        assertThat(bus.of(EnergyReported.class)).isEmpty();
        assertThat(rawLog.recent(phone, 10)).as("不把伪造的报文记到 808 终端名下").isEmpty();
    }

    @Test
    void hj1239UsesItsOwnLoginLayoutAndSessionName() {
        EmbeddedChannel ch = connect(EnergyDialect.HJ1239);

        GbFrame reply = request(ch, new GbFrame(Hj1239.LOGIN, GbFrame.CMD, VIN, GbFrame.PLAIN,
                Hj1239.Login.encode(BEIJING, 3, ICCID)));

        assertThat(reply.response).isEqualTo(GbFrame.OK);
        assertThat(sessions.get(VIN).getProtocol()).isEqualTo(AccessProtocol.HJ1239.sessionName());
        assertThat(bus.of(EnergyReported.class)).singleElement().satisfies(e -> {
            assertThat(e.protocol()).isEqualTo(Protocol.HJ1239);
            assertThat(e.data()).containsEntry("iccid", ICCID).containsEntry("serial", 3);
        });
        GbFrame time = request(ch, new GbFrame(Hj1239.TIME_SYNC, GbFrame.CMD, VIN, GbFrame.PLAIN, new byte[0]));
        assertThat(Gb32960.TimeSync.decode(time.data)).isEqualTo(LocalDateTime.ofInstant(NOW, ZONE));
    }

    @Test
    void pipelineHasTapBeforeBusinessHandlerAndNoBuiltInRawRecorder() {
        EmbeddedChannel ch = connect(EnergyDialect.GB32960);

        List<String> names = ch.pipeline().names();
        assertThat(names).doesNotContain("rawRecorder");
        assertThat(names.indexOf(EnergyFrameTap.NAME)).isEqualTo(names.indexOf(EnergyAccessServer.BUSINESS_HANDLER) - 1)
                .isGreaterThan(names.indexOf("gbFrameEncoder"));
    }

    // ---------------- 工具 ----------------

    private EmbeddedChannel connect(EnergyDialect dialect) {
        AccessProperties.Energy config = new AccessProperties.Energy(0);
        EnergyAccessServer server = new EnergyAccessConfiguration.Context(registry, sessionEvents, resolver, rawLog, bus,
                metrics, ZONE, clock).server(dialect, config);
        return new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel ch) {
                server.delegate().getTcpServer().initPipeline(ch.pipeline());
            }
        });
    }

    /** 发一帧，取平台的应答（协议库编码后的字节再解回来）。 */
    private static GbFrame request(EmbeddedChannel ch, GbFrame frame) {
        ch.writeInbound(wire(frame));
        ByteBuf out = ch.readOutbound();
        assertThat(out).as("应答 0x%02X", frame.command).isNotNull();
        EmbeddedChannel decoder = new EmbeddedChannel(new GbFrameDecoder());
        decoder.writeInbound(out);
        GbFrame reply = decoder.readInbound();
        assertThat(reply.command).isEqualTo(frame.command);
        return reply;
    }

    private static ByteBuf wire(GbFrame frame) {
        ByteBuf buf = Unpooled.buffer();
        frame.encode(buf);
        return buf;
    }

    private static Gb32960.Realtime realtime() {
        Gb32960.Realtime r = new Gb32960.Realtime();
        r.time = BEIJING;
        r.vehicleStatus = 1;
        r.speed = 45.5;
        r.mileage = 1234.5;
        r.soc = 80;
        r.located = true;
        r.lng = 114.05;
        r.lat = 22.54;
        return r;
    }
}
