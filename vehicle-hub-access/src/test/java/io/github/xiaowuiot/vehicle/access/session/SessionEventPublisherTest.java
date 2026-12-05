package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceDisconnected;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class SessionEventPublisherTest {

    private final CapturingBus bus = new CapturingBus();
    private final SessionManager sessions = new SessionManager();
    private final AccessMetrics metrics = new AccessMetrics(null);
    private final LocalSessionRegistry registry = new LocalSessionRegistry(sessions, "0");
    private SessionEventPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new SessionEventPublisher(bus, new DeviceResolver(DeviceDirectory.NONE), registry, metrics,
                Clock.systemUTC());
        sessions.addListener(publisher);
    }

    @Test
    void replacedSessionIsReportedOnceAndOldConnectionCloseIsSilent() {
        EmbeddedChannel first = new EmbeddedChannel();
        EmbeddedChannel second = new EmbeddedChannel();
        publisher.online(sessions.register("T1", "jt808", first));
        publisher.online(sessions.register("T1", "jt808", second));

        // 旧连接晚到的断开事件不能把新会话报成离线
        sessions.disconnected("jt808", first);

        assertThat(bus.of(DeviceConnected.class)).hasSize(2);
        assertThat(bus.of(DeviceDisconnected.class)).singleElement()
                .satisfies(e -> assertThat(e.reason()).isEqualTo("被新连接顶替"));
        assertThat(registry.isOnline("T1")).isTrue();
        assertThat(metrics.sessions(AccessProtocol.JT808)).isEqualTo(1);
    }

    @Test
    void disconnectCarriesCloseReason() {
        EmbeddedChannel ch = new EmbeddedChannel();
        sessions.register("T1", "jt808", ch);
        SessionManager.closeReason(ch, "心跳超时");
        ch.close();
        sessions.disconnected("jt808", ch);

        assertThat(bus.of(DeviceDisconnected.class)).singleElement()
                .satisfies(e -> assertThat(e.reason()).isEqualTo("心跳超时"));
        assertThat(metrics.sessions(AccessProtocol.JT808)).isZero();
    }

    @Test
    void offlineWhileConnectionAliveUsesRecordedReason() {
        EmbeddedChannel ch = new EmbeddedChannel();
        Session session = sessions.register("LVIN0000000000001", "gb32960", ch);
        publisher.online(session);
        ch.attr(SessionEventPublisher.OFFLINE_REASON).set("车辆登出");
        sessions.unregister(ch);

        DeviceDisconnected e = bus.of(DeviceDisconnected.class).getFirst();
        assertThat(e.reason()).isEqualTo("车辆登出");
        assertThat(e.protocol()).isEqualTo(io.github.xiaowuiot.vehicle.core.device.Protocol.GB32960);
        assertThat(bus.of(DeviceConnected.class).getFirst().session().protocolVersion()).isEqualTo("2016");
    }
}
