package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.Hj1322;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.ProxyProtocols;
import io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 接入端口开 PROXY 协议：负载均衡转来的连接，会话、上线事件里的终端地址是 PROXY 头里的真实地址；不开时和以前一样。
 */
class ProxyProtocolAccessTest {

    private static final String MEIN = "MEIN0000000000001";
    private static final LocalDateTime BEIJING = LocalDateTime.of(2026, 12, 16, 9, 30);
    private static final InetSocketAddress LB = new InetSocketAddress(ip("10.0.0.5"), 41000);

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T01:30:00Z"), ZoneOffset.UTC);
    private final CapturingBus bus = new CapturingBus();
    private final SessionManager sessions = new SessionManager();
    private final LocalSessionRegistry registry = new LocalSessionRegistry(sessions, "0");
    private final AccessMetrics metrics = new AccessMetrics(null);
    private final InMemoryRawMessageLog rawLog = new InMemoryRawMessageLog(20, 100, 1024, null, clock);
    private final DeviceResolver resolver = new DeviceResolver(DeviceDirectory.NONE);
    private final SessionEventPublisher sessionEvents = new SessionEventPublisher(bus, resolver, registry, metrics, clock);

    {
        sessions.addListener(sessionEvents);
    }

    /** 能指定对端地址的 EmbeddedChannel */
    static final class Peer extends EmbeddedChannel {
        private final InetSocketAddress remote;

        Peer(InetSocketAddress remote) {
            super(false, false);
            this.remote = remote;
        }

        @Override
        protected SocketAddress remoteAddress0() {
            return remote;
        }
    }

    private static InetAddress ip(String s) {
        try {
            return InetAddress.getByName(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Peer connect(AccessProperties.Energy config) throws Exception {
        EnergyAccessServer server = new EnergyAccessConfiguration.Context(registry, sessionEvents, resolver, rawLog, bus,
                metrics, ZoneId.of("Asia/Shanghai"), clock).server(EnergyDialect.HJ1322, config);
        Peer ch = new Peer(LB);
        server.delegate().getTcpServer().initPipeline(ch.pipeline());
        ch.register();
        return ch;
    }

    private static ByteBuf login() {
        ByteBuf buf = Unpooled.buffer();
        GbFrame.gb17691(Hj1322.LOGIN, MEIN, 1, GbFrame.PLAIN,
                Hj1322.Login.encode(BEIJING, 1, "89860000000000000001")).encode(buf);
        return buf;
    }

    @Test
    void realAddressFromProxyHeaderReachesSessionAndEvents() throws Exception {
        AccessProperties.Energy config = new AccessProperties.Energy(0);
        config.getProxyProtocol().setEnabled(true);
        config.getProxyProtocol().setTrustedProxies(List.of("10.0.0.0/24"));
        Peer ch = connect(config);

        ByteBuf in = Unpooled.copiedBuffer("PROXY TCP4 198.51.100.23 10.0.0.1 52000 7816\r\n", StandardCharsets.US_ASCII);
        in.writeBytes(login());
        ch.writeInbound(in);

        assertThat(sessions.get(MEIN)).isNotNull();
        assertThat(registry.find(MEIN)).get()
                .satisfies(s -> assertThat(s.remoteAddress()).isEqualTo("198.51.100.23:52000"));
        assertThat(bus.of(DeviceConnected.class)).singleElement()
                .satisfies(e -> assertThat(e.session().remoteAddress()).isEqualTo("198.51.100.23:52000"));
        ch.finishAndReleaseAll();
    }

    @Test
    void balancerWithoutProxyHeaderIsRejected() throws Exception {
        AccessProperties.Energy config = new AccessProperties.Energy(0);
        config.getProxyProtocol().setEnabled(true);
        config.getProxyProtocol().setTrustedProxies(List.of("10.0.0.0/24"));
        Peer ch = connect(config);

        ch.writeInbound(login());

        assertThat(ch.isOpen()).isFalse();
        assertThat(sessions.get(MEIN)).isNull();
        assertThat(bus.of(DeviceConnected.class)).isEmpty();
    }

    @Test
    void offByDefaultKeepsSocketAddress() throws Exception {
        AccessProperties.Energy config = new AccessProperties.Energy(0);
        assertThat(config.getProxyProtocol().isEnabled()).isFalse();
        Peer ch = connect(config);

        ch.writeInbound(login());

        assertThat(registry.find(MEIN)).get()
                .satisfies(s -> assertThat(s.remoteAddress()).isEqualTo("10.0.0.5:41000"));
        assertThat(ch.pipeline().get(ProxyProtocol.DECODER)).isNull();
        ch.finishAndReleaseAll();
    }

    @Test
    void propertiesConvertAndValidate() {
        ProxyProtocolProperties p = new ProxyProtocolProperties();
        assertThat(ProxyProtocols.of(p)).as("默认关闭").isNull();
        p.setEnabled(true);
        p.setTrustedProxies(List.of("100.64.0.0/10", "10.1.2.3"));
        p.setAllowDirect(true);
        p.setHeaderTimeout(Duration.ofSeconds(3));
        ProxyProtocol proxy = ProxyProtocols.of(p);
        assertThat(proxy.allowDirect()).isTrue();
        assertThat(proxy.headerTimeoutMillis()).isEqualTo(3000);
        assertThat(proxy.trusts(ip("100.100.1.1"))).isTrue();
        assertThat(proxy.trusts(ip("10.1.2.4"))).isFalse();

        p.setTrustedProxies(List.of("slb.example.com"));
        assertThatThrownBy(() -> ProxyProtocols.of(p)).as("写域名启动时就报错").isInstanceOf(IllegalArgumentException.class);
    }
}
