package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.Register;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808Codecs;
import io.github.xiaowuiot.protocol.jt808.server.Jt808ServerHandler;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.auth.InMemoryDeviceAuthenticator;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator.Registration;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 808 接入服务的装配：旁路经协议库的 pipelineCustomizer 插在约定位置，应答通知打开、自带的原始报文记录关闭。
 */
class Jt808AccessServerTest {

    private final Clock clock = Clock.systemUTC();
    private final CapturingBus bus = new CapturingBus();
    private final SessionManager sessions = new SessionManager();
    private final AccessMetrics metrics = new AccessMetrics(null);
    private final InMemoryRawMessageLog rawLog = new InMemoryRawMessageLog(20, 100, 1024, null, clock);
    private final DeviceResolver resolver = new DeviceResolver(DeviceDirectory.NONE);
    private final BlockingTasks blocking = new BlockingTasks("test-io", 1);
    private final AtomicReference<Registration> registered = new AtomicReference<>();

    @AfterEach
    void tearDown() {
        blocking.close();
    }

    @Test
    void tapsAreInstalledAroundTheProtocolLibraryCodecs() {
        EmbeddedChannel ch = connect(newServer());

        List<String> names = ch.pipeline().names();
        assertThat(names).doesNotContain("rawRecorder");
        int frameTap = names.indexOf(Jt808FrameTap.NAME);
        assertThat(frameTap).isEqualTo(names.indexOf(Jt808AccessServer.FRAME_ENCODER) + 1)
                .isLessThan(names.indexOf("jt808MessageDecoder"));
        assertThat(names.indexOf(Jt808MessageTap.NAME)).isEqualTo(names.indexOf(Jt808AccessServer.BUSINESS_HANDLER) - 1);
        assertThat(ch.pipeline().get(Jt808ServerHandler.class).isNotifyResponses()).isTrue();
    }

    @Test
    void registerFrameIsRecordedOnceAndCarriesRemoteAddress() {
        EmbeddedChannel ch = connect(newServer());

        Register register = new Register().setProvince(44).setCity(300).setMakerId("TEST1").setModel("M1")
                .setTerminalId("T000001").setPlateColor(2).setPlate("粤B12345");
        ch.writeInbound(frame(MessageId.REGISTER, register));

        assertThat(ch.<Object>readOutbound()).as("注册应答").isNotNull();
        assertThat(registered.get().remoteAddress()).as("消息旁路把连接地址带给鉴权").isNotNull();
        List<RawMessageLog.RawMessage> raw = rawLog.recent(TestSupport.TERMINAL, 10);
        assertThat(raw).extracting(RawMessageLog.RawMessage::direction)
                .containsExactlyInAnyOrder(RawMessageLog.Direction.UP, RawMessageLog.Direction.DOWN);
        assertThat(raw).filteredOn(m -> m.direction() == RawMessageLog.Direction.UP).singleElement()
                .satisfies(m -> assertThat(m.messageId()).isEqualTo(MessageId.REGISTER));
        assertThat(metrics.messages(AccessProtocol.JT808, RawMessageLog.Direction.UP)).isEqualTo(1);
    }

    // ---------------- 工具 ----------------

    private Jt808AccessServer newServer() {
        AccessProperties.Jt808 config = new AccessProperties.Jt808();
        config.setPort(0);
        var authenticator = new InMemoryDeviceAuthenticator() {
            @Override
            public RegistrationResult register(Registration registration) {
                registered.set(registration);
                return super.register(registration);
            }
        };
        var registry = new LocalSessionRegistry(sessions, "0");
        var sessionEvents = new SessionEventPublisher(bus, resolver, registry, metrics, clock);
        var uplink = new Jt808UplinkHandler(bus, resolver, new LocationTranslator(ZoneId.of("Asia/Shanghai")), null,
                blocking, clock);
        return new Jt808AccessServer(config, sessions, new Jt808AuthAdapter(authenticator), uplink,
                new Jt808FrameTap(rawLog, bus, resolver, metrics, clock), new Jt808MessageTap(sessionEvents), metrics);
    }

    private static EmbeddedChannel connect(Jt808AccessServer server) {
        return new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel ch) {
                server.delegate().getTcpServer().initPipeline(ch.pipeline());
            }
        });
    }

    /** 用协议库的编码器把消息编成线路上的字节（7E 包头、转义、校验码）。 */
    private static ByteBuf frame(int msgId, Object body) {
        EmbeddedChannel encoder = new EmbeddedChannel();
        Jt808Codecs.addTo(encoder.pipeline());
        encoder.writeOutbound(new Jt808Message(Jt808Header.of(Jt808Version.V2013, TestSupport.TERMINAL, msgId, 0), body));
        return encoder.readOutbound();
    }
}
