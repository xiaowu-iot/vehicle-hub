package io.github.xiaowuiot.vehicle.access;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Extension;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.body.BodyDecoder;
import io.github.xiaowuiot.protocol.jt808.body.Jt808Body;
import io.github.xiaowuiot.protocol.jt808.codec.BodyDecoders;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 测试工具：报文一律用协议库编码、再用协议库登记的解码器解出来，和线上走的是同一套代码，不手写十六进制。
 */
public final class TestSupport {

    public static final String TERMINAL = "13800138000";

    static {
        ActiveSafetyExtension.register();
        Jt1078Extension.register();
    }

    private TestSupport() {
    }

    /** 确保扩展消息已登记（静态初始化里做，调用一次即可）。 */
    public static void registerExtensions() {
    }

    public static Jt808Header header(Jt808Version version, int msgId) {
        return Jt808Header.of(version, TERMINAL, msgId, 1);
    }

    /** 消息体 → 字节（按指定版本）。 */
    public static byte[] encode(Jt808Version version, int msgId, Jt808Body body) {
        ByteBuf buf = Unpooled.buffer();
        try {
            body.encode(buf, header(version, msgId));
            return ByteBufUtil.getBytes(buf);
        } finally {
            buf.release();
        }
    }

    /** 编码后用协议库登记的解码器解回来，得到和线上一样的消息。 */
    public static Jt808Message roundTrip(Jt808Version version, int msgId, Jt808Body body) {
        Jt808Header header = header(version, msgId);
        byte[] bytes = encode(version, msgId, body);
        BodyDecoder<?> decoder = BodyDecoders.get(msgId);
        if (decoder == null) {
            throw new IllegalStateException("协议库没有登记 0x%04X 的解码器".formatted(msgId));
        }
        return new Jt808Message(header, decoder.decode(Unpooled.wrappedBuffer(bytes), header));
    }

    public static Jt808Message roundTrip(int msgId, Jt808Body body) {
        return roundTrip(Jt808Version.V2013, msgId, body);
    }

    /** 同步记录发布的事件，单元测试里不需要真的订阅。 */
    public static final class CapturingBus implements EventBus {

        public final List<HubEvent> events = new CopyOnWriteArrayList<>();
        private final boolean subscribed;

        public CapturingBus() {
            this(true);
        }

        public CapturingBus(boolean subscribed) {
            this.subscribed = subscribed;
        }

        @Override
        public void publish(HubEvent event) {
            events.add(event);
        }

        @Override
        public Subscription subscribe(Spec spec, Handler handler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Subscription subscribeBatch(Spec spec, BatchHandler handler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasSubscribers(EventType type) {
            return subscribed;
        }

        @Override
        public List<Stats> stats() {
            return List.of();
        }

        public <T extends HubEvent> List<T> of(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }
}
