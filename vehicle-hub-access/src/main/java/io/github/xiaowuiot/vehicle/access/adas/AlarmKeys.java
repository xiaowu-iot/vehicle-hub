package io.github.xiaowuiot.vehicle.access.adas;

import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.Dialect;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.util.UUID;

/**
 * 报警标识号 ↔ 十六进制。
 * <p>
 * 平台上下游只传十六进制字符串（与协议无关），下发 0x9208 时按长度还原：16 字节是苏标、39 字节是粤标，
 * 方言跟着终端上报的走，不需要平台记住每台终端用的是哪个地方标准。
 */
public final class AlarmKeys {

    private AlarmKeys() {
    }

    public static String encode(AlarmMark mark) {
        ByteBuf buf = Unpooled.buffer(mark.getDialect().markLength());
        try {
            mark.encode(buf);
            return Values.hex(ByteBufUtil.getBytes(buf));
        } finally {
            buf.release();
        }
    }

    /**
     * @throws IllegalArgumentException 不是合法的十六进制，或长度不是任何已知标准的报警标识号长度
     */
    public static AlarmMark decode(String alarmKey) {
        if (alarmKey == null || alarmKey.isBlank()) {
            throw new IllegalArgumentException("报警标识号为空");
        }
        byte[] bytes = Values.fromHex(alarmKey);
        Dialect dialect = Dialect.ofMarkLength(bytes.length);
        if (dialect == null) {
            throw new IllegalArgumentException("报警标识号长度 " + bytes.length + " 字节，不是已知的地方标准");
        }
        return AlarmMark.decode(Unpooled.wrappedBuffer(bytes), dialect);
    }

    /** 方言的简称：SU 苏标、GD 粤标，新增方言时补在这里。 */
    public static String dialectCode(Dialect dialect) {
        return switch (dialect) {
            case JIANGSU -> "SU";
            case GUANGDONG -> "GD";
        };
    }

    /** 平台分配的报警编号：32 个字符（0x9208 里是 32 字节 ASCII），全局唯一。 */
    public static String newAlarmNo() {
        UUID uuid = UUID.randomUUID();
        return "%016x%016x".formatted(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits());
    }
}
