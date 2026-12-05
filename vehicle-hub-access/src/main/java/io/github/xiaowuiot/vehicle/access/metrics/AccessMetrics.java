package io.github.xiaowuiot.vehicle.access.metrics;

import io.github.xiaowuiot.protocol.codec.frame.DiscardReason;
import io.github.xiaowuiot.protocol.codec.server.ConnectionLimiter;
import io.github.xiaowuiot.protocol.codec.server.TcpServer;
import io.github.xiaowuiot.protocol.codec.stats.CodecStats;
import io.github.xiaowuiot.protocol.codec.stats.IoStats;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Stream;

/**
 * 接入指标。计数始终用 {@link LongAdder} 记在本地（几十个 IO 线程同时累加也不争抢），
 * 有 {@link MeterRegistry} 时再以函数式指标暴露出去，没有时零开销。
 * <pre>
 * vh.access.sessions{protocol}               在线会话数
 * vh.access.messages{protocol,direction}     收发报文数（808 按帧计，32960 按数据包计）
 * vh.access.decode.failures{reason}          解码丢弃数（切帧、校验、消息体解析失败）
 * vh.access.connections{server}              TCP 连接数（含未鉴权）
 * vh.access.bytes{server,direction}          收发字节数
 * vh.access.connections.rejected{server}     超过连接数上限被拒绝的连接
 * </pre>
 */
public class AccessMetrics {

    private final MeterRegistry registry;
    private final Map<AccessProtocol, AtomicInteger> sessions = new EnumMap<>(AccessProtocol.class);
    private final Map<AccessProtocol, LongAdder[]> messages = new EnumMap<>(AccessProtocol.class);

    public AccessMetrics(MeterRegistry registry) {
        this.registry = registry;
        for (AccessProtocol p : AccessProtocol.values()) {
            sessions.put(p, new AtomicInteger());
            messages.put(p, new LongAdder[]{new LongAdder(), new LongAdder()});
        }
        if (registry != null) {
            bindCommon(registry);
        }
    }

    public void sessionOpened(AccessProtocol protocol) {
        sessions.get(protocol).incrementAndGet();
    }

    public void sessionClosed(AccessProtocol protocol) {
        sessions.get(protocol).decrementAndGet();
    }

    public void message(AccessProtocol protocol, Direction direction) {
        messages.get(protocol)[direction.ordinal()].increment();
    }

    public int sessions(AccessProtocol protocol) {
        return sessions.get(protocol).get();
    }

    public long messages(AccessProtocol protocol, Direction direction) {
        return messages.get(protocol)[direction.ordinal()].sum();
    }

    /** 接入服务创建后登记网络层统计。 */
    public void bindServer(String server, TcpServer tcp) {
        if (registry == null) {
            return;
        }
        IoStats io = tcp.getIoStats();
        Gauge.builder("vh.access.connections", io, IoStats::connections).tag("server", server)
                .description("TCP 连接数（含未鉴权）").register(registry);
        FunctionCounter.builder("vh.access.bytes", io, IoStats::bytesIn).tags("server", server, "direction", "in")
                .baseUnit("bytes").register(registry);
        FunctionCounter.builder("vh.access.bytes", io, IoStats::bytesOut).tags("server", server, "direction", "out")
                .baseUnit("bytes").register(registry);
        ConnectionLimiter limiter = tcp.getLimiter();
        if (limiter != null) {
            FunctionCounter.builder("vh.access.connections.rejected", limiter, ConnectionLimiter::rejected)
                    .tag("server", server).register(registry);
        }
    }

    private void bindCommon(MeterRegistry registry) {
        sessions.forEach((protocol, count) -> Gauge.builder("vh.access.sessions", count, AtomicInteger::get)
                .tag("protocol", protocol.protocol().name()).description("在线会话数").register(registry));
        messages.forEach((protocol, adders) -> {
            for (Direction d : Direction.values()) {
                FunctionCounter.builder("vh.access.messages", adders[d.ordinal()], LongAdder::sum)
                        .tags("protocol", protocol.protocol().name(), "direction", d.name().toLowerCase())
                        .description("收发报文数").register(registry);
            }
        });
        // 协议库的丢弃计数是全局的、按原因分类；原因是固定的几种，预先登记
        for (String reason : decodeFailureReasons()) {
            FunctionCounter.builder("vh.access.decode.failures", reason, AccessMetrics::codecCount)
                    .tag("reason", reason).description("解码丢弃数").register(registry);
        }
    }

    static List<String> decodeFailureReasons() {
        List<String> reasons = new ArrayList<>();
        Stream.of(DiscardReason.values()).map(r -> "frame." + r.name()).forEach(reasons::add);
        reasons.add("jt808.drop");
        reasons.add("jt808.body");
        return reasons;
    }

    private static double codecCount(String key) {
        LongAdder adder = CodecStats.all().get(key);
        return adder == null ? 0 : adder.sum();
    }
}
