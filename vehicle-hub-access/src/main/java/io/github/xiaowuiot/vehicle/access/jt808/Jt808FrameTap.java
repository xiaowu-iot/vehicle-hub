package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.codec.util.BcdUtils;
import io.github.xiaowuiot.protocol.codec.util.Checksums;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808Codecs;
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
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import lombok.RequiredArgsConstructor;

import java.time.Clock;

/**
 * 帧级旁路：放在切帧器之后、消息解码器之前，上下行都能看到「一帧」（已还原转义、含校验码）。
 * <ul>
 *   <li>每一帧记进 {@link InMemoryRawMessageLog}（还原成线路上的形式：首尾 7E、转义），鉴权之前的帧按消息头里的手机号归档，
 *       注册、鉴权失败的报文也能查到；</li>
 *   <li>有订阅者时，已鉴权终端的上行帧发 {@link RawFrameReceived}（808 转发、报文监视用）；</li>
 *   <li>收发计数。</li>
 * </ul>
 * 无状态，所有连接共用一个实例。只读不改，原样往下传。
 */
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class Jt808FrameTap extends ChannelDuplexHandler {

    public static final String NAME = "vhFrameTap";

    private final InMemoryRawMessageLog rawLog;
    private final EventBus bus;
    private final DeviceResolver resolver;
    private final AccessMetrics metrics;
    private final Clock clock;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (msg instanceof ByteBuf frame) {
            observe(ctx.channel(), Direction.UP, frame);
        }
        ctx.fireChannelRead(msg);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        if (msg instanceof ByteBuf frame) {
            observe(ctx.channel(), Direction.DOWN, frame);
        }
        ctx.write(msg, promise);
    }

    private void observe(Channel channel, Direction direction, ByteBuf frame) {
        metrics.message(AccessProtocol.JT808, direction);
        Session session = SessionManager.get(channel);
        String terminalId = session != null ? session.getDeviceId() : terminalIdOf(frame);
        if (terminalId == null) {
            return;
        }
        int start = frame.readerIndex();
        int length = frame.readableBytes();
        int messageId = length >= 2 ? frame.getUnsignedShort(start) : -1;
        String problem = direction == Direction.UP ? checksumProblem(frame) : null;
        byte[] wire = toWire(channel, frame);
        rawLog.record(terminalId, direction, Protocol.JT808, messageId, wire, problem);
        if (direction == Direction.UP && session != null && problem == null && bus.hasSubscribers(EventType.RAW_FRAME)) {
            // 事件给自己的一份拷贝：数组是可变的，不能和报文记录共用
            bus.publish(new RawFrameReceived(resolver.jt808(terminalId), Protocol.JT808, messageId, wire.clone(),
                    clock.instant()));
        }
    }

    /** 还原成线路上的形式：7E + 转义后的内容 + 7E。 */
    private static byte[] toWire(Channel channel, ByteBuf frame) {
        ByteBuf wire = channel.alloc().heapBuffer(frame.readableBytes() + 16);
        try {
            wire.writeByte(Jt808Codecs.DELIMITER);
            Jt808Codecs.ESCAPER.escape(frame.duplicate(), wire);
            wire.writeByte(Jt808Codecs.DELIMITER);
            return ByteBufUtil.getBytes(wire);
        } finally {
            wire.release();
        }
    }

    private static String checksumProblem(ByteBuf frame) {
        int length = frame.readableBytes();
        if (length < 13) {
            return Messages.get("access.frame.tooShort");
        }
        int start = frame.readerIndex();
        int expected = frame.getUnsignedByte(start + length - 1);
        int actual = Checksums.bcc(frame, start, length - 1);
        return expected == actual ? null : Messages.get("access.frame.checksum", "%02X".formatted(expected), "%02X".formatted(actual));
    }

    /**
     * 鉴权前没有会话，从消息头取手机号：bit14 为 1 是 2019 版（版本号 1 字节 + BCD[10]），否则 BCD[6]。
     * 去掉前导 0 与协议库的设备号规则一致。
     */
    static String terminalIdOf(ByteBuf frame) {
        int start = frame.readerIndex();
        if (frame.readableBytes() < 13) {
            return null;
        }
        try {
            boolean v2019 = (frame.getUnsignedShort(start + 2) >> 14 & 1) == 1;
            int offset = v2019 ? 5 : 4;
            int length = v2019 ? 10 : 6;
            if (frame.readableBytes() < offset + length) {
                return null;
            }
            String phone = BcdUtils.readBcd(frame.slice(start + offset, length), length);
            int i = 0;
            while (i < phone.length() - 1 && phone.charAt(i) == '0') {
                i++;
            }
            return phone.substring(i);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
