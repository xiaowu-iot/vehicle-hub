package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.codec.util.RateLimitedLog;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RawFrameReceived;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import lombok.RequiredArgsConstructor;
import org.slf4j.LoggerFactory;

import java.time.Clock;

/**
 * 32960 / HJ 1239 / HJ 1322 的帧级旁路：放在协议库的帧编码器和业务 Handler 之间，上下行都能看到完整的 {@link GbFrame}。
 * <ul>
 *   <li>收发计数；每一帧记进 {@link InMemoryRawMessageLog}，有订阅者时上行帧发 {@link RawFrameReceived}；</li>
 *   <li>没有 VIN 的帧直接丢弃（不应答），后面的会话、事件都以 VIN 为键；</li>
 *   <li>没登入就发数据的车辆（不少终端重连后不重新登入）按第一条合法数据建会话，同一连接上换了 VIN 按新车处理。
 *       登入由协议库处理，这里不碰。</li>
 * </ul>
 * 无状态，所有连接共用一个实例。
 */
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class EnergyFrameTap extends ChannelDuplexHandler {

    public static final String NAME = "vhEnergyTap";

    private static final RateLimitedLog FAILURE_LOG =
            new RateLimitedLog(LoggerFactory.getLogger(EnergyFrameTap.class), 1000);

    private final EnergyDialect dialect;
    private final SessionManager sessions;
    private final DeviceResolver resolver;
    private final InMemoryRawMessageLog rawLog;
    private final EventBus bus;
    private final AccessMetrics metrics;
    private final Clock clock;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof GbFrame frame)) {
            ctx.fireChannelRead(msg);
            return;
        }
        metrics.message(dialect.protocol(), Direction.UP);
        if (frame.vin == null || frame.vin.isBlank()) {
            FAILURE_LOG.warn("收到没有 VIN 的数据包，丢弃", ctx.channel() + " " + frame, null);
            return;
        }
        if (heldByJt808(frame.vin)) {
            // 这几个标准不鉴权，VIN 是车辆自己报的：所有接入服务共用一个会话表，若放行，随便一个连接报一个
            // 808 终端号当 VIN 就能把那台在线的 808 终端顶下线（登入也一样，所以在协议库的 Handler 之前拦）
            FAILURE_LOG.warn("数据包的 VIN 与在线的 808 终端号相同，丢弃", ctx.channel() + " " + frame, null);
            return;
        }
        byte[] wire = encode(ctx, frame);
        rawLog.record(frame.vin, Direction.UP, protocol(), frame.command, wire, null);
        if (dialect.command(frame.command) != EnergyDialect.Command.LOGIN) {
            ensureSession(ctx, frame.vin);
        }
        if (bus.hasSubscribers(EventType.RAW_FRAME)) {
            // 事件给自己的一份拷贝：数组是可变的，不能和报文记录共用
            bus.publish(new RawFrameReceived(resolver.vin(frame.vin), protocol(), frame.command, wire.clone(),
                    clock.instant()));
        }
        ctx.fireChannelRead(frame);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        if (msg instanceof GbFrame reply) {
            metrics.message(dialect.protocol(), Direction.DOWN);
            rawLog.record(reply.vin, Direction.DOWN, protocol(), reply.command, encode(ctx, reply), null);
        }
        ctx.write(msg, promise);
    }

    private boolean heldByJt808(String vin) {
        Session existing = sessions.get(vin);
        return existing != null && existing.isActive() && AccessProtocol.JT808.sessionName().equals(existing.getProtocol());
    }

    /** 协议库只在登入时建会话：没登入的、换了 VIN 的在这里补上，协议库的 Handler 随后就认这个会话。 */
    private void ensureSession(ChannelHandlerContext ctx, String vin) {
        Session current = SessionManager.get(ctx.channel());
        if (current == null || !current.getDeviceId().equals(vin)) {
            sessions.register(vin, dialect.protocol().sessionName(), ctx.channel());
        }
    }

    private Protocol protocol() {
        return dialect.protocol().protocol();
    }

    /** 还原成线路上的字节：帧在切包时已经解析成对象，这里再编一次。 */
    private static byte[] encode(ChannelHandlerContext ctx, GbFrame frame) {
        ByteBuf buf = ctx.alloc().heapBuffer(frame.data.length + 32);
        try {
            frame.encode(buf);
            return ByteBufUtil.getBytes(buf);
        } finally {
            buf.release();
        }
    }
}
