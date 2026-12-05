package io.github.xiaowuiot.vehicle.access.metrics;

import io.github.xiaowuiot.protocol.codec.server.TcpServer;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccessMetricsTest {

    @Test
    void exposesSessionsMessagesAndDecodeFailures() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AccessMetrics metrics = new AccessMetrics(registry);

        metrics.sessionOpened(AccessProtocol.JT808);
        metrics.sessionOpened(AccessProtocol.JT808);
        metrics.sessionClosed(AccessProtocol.JT808);
        metrics.sessionOpened(AccessProtocol.GB32960);
        metrics.message(AccessProtocol.JT808, Direction.UP);
        metrics.message(AccessProtocol.JT808, Direction.UP);
        metrics.message(AccessProtocol.JT808, Direction.DOWN);

        assertThat(registry.get("vh.access.sessions").tag("protocol", "JT808").gauge().value()).isEqualTo(1);
        assertThat(registry.get("vh.access.sessions").tag("protocol", "GB32960").gauge().value()).isEqualTo(1);
        assertThat(registry.get("vh.access.messages").tags("protocol", "JT808", "direction", "up")
                .functionCounter().count()).isEqualTo(2);
        assertThat(registry.get("vh.access.messages").tags("protocol", "JT808", "direction", "down")
                .functionCounter().count()).isEqualTo(1);
        assertThat(registry.find("vh.access.decode.failures").tag("reason", "jt808.body").functionCounter()).isNotNull();
        assertThat(registry.find("vh.access.decode.failures").tag("reason", "frame.BAD_CHECKSUM").functionCounter())
                .isNotNull();
    }

    @Test
    void serverStatsAreBoundWhenRegistryPresent() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TcpServer server = new TcpServer("测试服务", "test", 0, 60, 0, pipeline -> {
        }, () -> {
        });
        server.setConnectionLimits(10, 0);

        new AccessMetrics(registry).bindServer("test", server);

        assertThat(registry.get("vh.access.connections").tag("server", "test").gauge().value()).isZero();
        assertThat(registry.get("vh.access.bytes").tags("server", "test", "direction", "in").functionCounter()).isNotNull();
        assertThat(registry.get("vh.access.connections.rejected").tag("server", "test").functionCounter()).isNotNull();
    }

    @Test
    void worksWithoutRegistry() {
        AccessMetrics metrics = new AccessMetrics(null);
        metrics.sessionOpened(AccessProtocol.HJ1239);
        metrics.message(AccessProtocol.HJ1239, Direction.UP);
        assertThat(metrics.sessions(AccessProtocol.HJ1239)).isEqualTo(1);
        assertThat(metrics.messages(AccessProtocol.HJ1239, Direction.UP)).isEqualTo(1);
    }
}
