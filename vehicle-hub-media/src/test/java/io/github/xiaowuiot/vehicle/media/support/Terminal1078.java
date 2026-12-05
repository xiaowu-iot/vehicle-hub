package io.github.xiaowuiot.vehicle.media.support;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * 模拟终端推流：用协议库把一帧编码成 1078 RTP 包（超过 950 字节按第一包 / 中间包 / 最后一包拆分）。
 */
public final class Terminal1078 {

    public static final byte[] SPS = {0, 0, 0, 1, 0x67, 0x42, (byte) 0xC0, 0x1E, (byte) 0x8C, 0x68};
    public static final byte[] PPS = {0, 0, 0, 1, 0x68, (byte) 0xCE, 0x3C, (byte) 0x80};

    private final String sim;
    private final int channel;
    private int seq;

    public Terminal1078(String sim, int channel) {
        this.sim = sim;
        this.channel = channel;
    }

    /** 关键帧：SPS + PPS + IDR（IDR 数据够大，会拆成多包）。 */
    public byte[] keyFrame(long timestamp, int idrBytes) {
        return video(Jt1078Packet.TYPE_I, timestamp, concat(SPS, PPS, nal(0x65, idrBytes)));
    }

    public byte[] interFrame(long timestamp, int bytes) {
        return video(Jt1078Packet.TYPE_P, timestamp, nal(0x41, bytes));
    }

    public byte[] audio(int payloadType, long timestamp, byte[] data) {
        return encode(new Jt1078Packet(payloadType, true, seq++, sim, channel, Jt1078Packet.TYPE_AUDIO,
                Jt1078Packet.ATOMIC, timestamp, 0, 0, data));
    }

    private byte[] video(int type, long timestamp, byte[] frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int parts = (frame.length + Jt1078Packet.MAX_BODY - 1) / Jt1078Packet.MAX_BODY;
        for (int i = 0; i < parts; i++) {
            int sub = parts == 1 ? Jt1078Packet.ATOMIC
                    : i == 0 ? Jt1078Packet.FIRST : i == parts - 1 ? Jt1078Packet.LAST : Jt1078Packet.MIDDLE;
            byte[] body = Arrays.copyOfRange(frame, i * Jt1078Packet.MAX_BODY,
                    Math.min(frame.length, (i + 1) * Jt1078Packet.MAX_BODY));
            out.writeBytes(encode(new Jt1078Packet(Jt1078Packet.PT_H264, i == parts - 1, seq++, sim, channel, type, sub,
                    timestamp, 0, 40, body)));
        }
        return out.toByteArray();
    }

    private byte[] encode(Jt1078Packet p) {
        ByteBuf buf = Unpooled.buffer();
        try {
            p.encode(buf, 6);
            byte[] b = new byte[buf.readableBytes()];
            buf.readBytes(b);
            return b;
        } finally {
            buf.release();
        }
    }

    /** 起始码 + NAL 头 + 填充（0x55 不会凑出起始码）。 */
    private static byte[] nal(int header, int size) {
        byte[] n = new byte[4 + size];
        n[3] = 1;
        n[4] = (byte) header;
        Arrays.fill(n, 5, n.length, (byte) 0x55);
        return n;
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
