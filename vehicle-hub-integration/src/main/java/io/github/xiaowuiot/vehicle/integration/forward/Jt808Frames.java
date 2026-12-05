package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.BodyDecoder;
import io.github.xiaowuiot.protocol.jt808.body.Jt808Body;
import io.github.xiaowuiot.protocol.jt808.codec.BodyDecoders;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808MessageEncoder;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.util.Arrays;
import java.util.Set;

/**
 * 808 帧的字节级操作。转发时尽量不解析消息体、只改流水号和校验码：原样转发最忠实，
 * 厂家扩展的附加信息、协议库不认识的消息都能带过去，性能也最好。
 * <p>
 * 这里的「帧」指反转义之后、去掉首尾 7E 的 消息头 + 消息体 + 校验码。
 */
final class Jt808Frames {

    private static final byte DELIMITER = 0x7E;
    private static final byte ESCAPE = 0x7D;

    /** 终端应答类消息：消息体第一个 WORD 是应答流水号，回给上游时要换成上游的流水号。 */
    static final Set<Integer> REPLY_WITH_SERIAL = Set.of(MessageId.QUERY_PARAMS_RESPONSE,
            MessageId.LOCATION_QUERY_RESPONSE, MessageId.QUESTION_ANSWER, MessageId.VEHICLE_CONTROL_RESPONSE,
            MessageId.RECORDER_UPLOAD, MessageId.STORED_MEDIA_QUERY_RESPONSE, MessageId.CAMERA_RESPONSE);

    /** 应答类消息全集（含没有应答流水号的）：只用于回复上游自己下发的指令，不原样转发。 */
    static final Set<Integer> RESPONSES = Set.of(MessageId.TERMINAL_GENERAL_RESPONSE, MessageId.QUERY_PARAMS_RESPONSE,
            MessageId.ATTRIBUTES_RESPONSE, MessageId.UPGRADE_RESULT, MessageId.LOCATION_QUERY_RESPONSE,
            MessageId.QUESTION_ANSWER, MessageId.VEHICLE_CONTROL_RESPONSE, MessageId.AREA_QUERY_RESPONSE,
            MessageId.RECORDER_UPLOAD, MessageId.STORED_MEDIA_QUERY_RESPONSE, MessageId.CAMERA_RESPONSE);

    /** 2011 / 2013 / 2019 版消息体格式不同、换版本转发时要重新编码的消息。 */
    private static final Set<Integer> VERSION_SENSITIVE = Set.of(MessageId.DRIVER_INFO, MessageId.MULTIMEDIA_DATA);

    private Jt808Frames() {
    }

    /** RAW_FRAME 事件里的整帧（可能带首尾 7E，未反转义）→ 消息头 + 消息体 + 校验码。 */
    static byte[] unescape(byte[] frame) {
        int start = 0;
        int end = frame.length;
        if (end > 0 && frame[0] == DELIMITER) {
            start++;
        }
        if (end > start && frame[end - 1] == DELIMITER) {
            end--;
        }
        byte[] out = new byte[end - start];
        int n = 0;
        for (int i = start; i < end; i++) {
            byte b = frame[i];
            if (b == ESCAPE && i + 1 < end) {
                byte next = frame[i + 1];
                if (next == 0x01) {
                    out[n++] = ESCAPE;
                    i++;
                    continue;
                }
                if (next == 0x02) {
                    out[n++] = DELIMITER;
                    i++;
                    continue;
                }
            }
            out[n++] = b;
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }

    static int msgId(byte[] raw) {
        return word(raw, 0);
    }

    static boolean v2019(byte[] raw) {
        return (word(raw, 2) >> 14 & 1) == 1;
    }

    static boolean subpackage(byte[] raw) {
        return (word(raw, 2) >> 13 & 1) == 1;
    }

    static int bodyOffset(byte[] raw) {
        return (v2019(raw) ? 17 : 12) + (subpackage(raw) ? 4 : 0);
    }

    static int bodyLength(byte[] raw) {
        return raw.length - 1 - bodyOffset(raw);
    }

    /** 长度够、校验码对、消息体长度和属性一致。坏帧不转发（上游会因为它断开连接）。 */
    static boolean valid(byte[] raw) {
        if (raw.length < 13) {
            return false;
        }
        int bodyOffset = bodyOffset(raw);
        return raw.length > bodyOffset && bcc(raw) == raw[raw.length - 1]
                && (word(raw, 2) & Jt808Header.MAX_BODY_LENGTH) == raw.length - 1 - bodyOffset;
    }

    /** 复制一份，换上新的流水号，重算校验码。 */
    static byte[] withSerial(byte[] raw, int serial) {
        byte[] copy = raw.clone();
        setWord(copy, v2019(copy) ? 15 : 10, serial);
        copy[copy.length - 1] = bcc(copy);
        return copy;
    }

    /** 应答类消息：同时换掉消息体开头的应答流水号。 */
    static byte[] withReplySerial(byte[] raw, int serial, int replySerial) {
        byte[] copy = withSerial(raw, serial);
        setWord(copy, bodyOffset(copy), replySerial);
        copy[copy.length - 1] = bcc(copy);
        return copy;
    }

    /**
     * 换版本转发：重写消息头（版本、手机号长度不同），版本相关的消息体按目标版本重新编码，其余消息体原样带过去。
     */
    static byte[] reheader(byte[] raw, Jt808Version target, int serial) {
        ByteBuf in = Unpooled.wrappedBuffer(raw, 0, raw.length - 1);
        Jt808Header old = Jt808Header.read(in);
        // 2019 版手机号 20 位，转 2013 版只能放 12 位：去掉前导 0 的设备号两边都放得下
        Jt808Header h = Jt808Header.of(target, old.deviceId(), old.getMsgId(), serial);
        h.setSubpackage(old.isSubpackage());
        h.setTotalPackets(old.getTotalPackets());
        h.setPacketNo(old.getPacketNo());
        byte[] body = ByteBufUtil.getBytes(in);
        if (!old.isSubpackage() && VERSION_SENSITIVE.contains(old.getMsgId())) {
            BodyDecoder<?> decoder = BodyDecoders.get(old.getMsgId());
            if (decoder != null) {
                try {
                    Object decoded = decoder.decode(Unpooled.wrappedBuffer(body), old);
                    if (decoded instanceof Jt808Body b) {
                        ByteBuf re = Unpooled.buffer(body.length + 32);
                        b.encode(re, h);
                        body = ByteBufUtil.getBytes(re);
                    }
                } catch (RuntimeException e) {
                    // 消息体本身不规范：原样带过去，让上游自己判断
                }
            }
        }
        ByteBuf out = Unpooled.buffer(body.length + 32);
        Jt808MessageEncoder.encode(new Jt808Message(h, body), out);
        return ByteBufUtil.getBytes(out);
    }

    static Jt808Version version(byte[] raw, Jt808Version sessionVersion) {
        if (v2019(raw)) {
            return Jt808Version.V2019;
        }
        return sessionVersion == Jt808Version.V2011 ? Jt808Version.V2011 : Jt808Version.V2013;
    }

    /** 两个版本的消息头一样（2011 和 2013 头相同），就不用重写消息头。 */
    static boolean sameHeader(Jt808Version a, Jt808Version b) {
        return (a == Jt808Version.V2019) == (b == Jt808Version.V2019);
    }

    static byte bcc(byte[] raw) {
        byte b = 0;
        for (int i = 0; i < raw.length - 1; i++) {
            b ^= raw[i];
        }
        return b;
    }

    static int word(byte[] raw, int offset) {
        return (raw[offset] & 0xFF) << 8 | raw[offset + 1] & 0xFF;
    }

    private static void setWord(byte[] raw, int offset, int value) {
        raw[offset] = (byte) (value >> 8);
        raw[offset + 1] = (byte) value;
    }
}
