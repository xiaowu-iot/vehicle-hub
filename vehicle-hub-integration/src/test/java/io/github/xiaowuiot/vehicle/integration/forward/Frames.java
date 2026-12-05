package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808Codecs;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808MessageEncoder;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.time.LocalDateTime;

/**
 * 测试用：用协议库编码真实的终端报文（不手写十六进制）。
 */
final class Frames {

    static final String PHONE = "13800138000";

    private Frames() {
    }

    /** 反转义后的 消息头+消息体+校验码。 */
    static byte[] raw(Jt808Version version, int msgId, int serial, Object body) {
        ByteBuf out = Unpooled.buffer();
        Jt808MessageEncoder.encode(new Jt808Message(Jt808Header.of(version, PHONE, msgId, serial), body), out);
        return ByteBufUtil.getBytes(out);
    }

    /** 线路上的整帧（带 7E、已转义），即接入层 RAW_FRAME 事件里的内容。 */
    static byte[] wire(byte[] raw) {
        ByteBuf out = Unpooled.buffer();
        out.writeByte(0x7E);
        Jt808Codecs.ESCAPER.escape(Unpooled.wrappedBuffer(raw), out);
        out.writeByte(0x7E);
        return ByteBufUtil.getBytes(out);
    }

    static Location location(double lat, double lng, int second) {
        return new Location().setLatitude(lat).setLongitude(lng).setSpeed(45.5).setDirection(90).setAltitude(20)
                .setStatus(3).setTime(LocalDateTime.of(2026, 12, 4, 8, 30, second)).putExtra(Location.EXTRA_MILEAGE, 12345L);
    }
}
