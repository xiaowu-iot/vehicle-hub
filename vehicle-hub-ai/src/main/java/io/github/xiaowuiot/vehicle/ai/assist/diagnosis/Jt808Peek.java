package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.RegisterResponse;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.io.ByteArrayOutputStream;
import java.util.HexFormat;
import java.util.Optional;

/**
 * 从原始报文里读出诊断需要的几个关键字段（消息 ID、通用应答结果、注册应答结果）。
 * 消息头和消息体的解码用协议库，这里只负责去掉首尾 7E 和反转义。
 */
public final class Jt808Peek {

    public static final int TERMINAL_REGISTER = 0x0100;
    public static final int TERMINAL_AUTH = 0x0102;
    public static final int PLATFORM_GENERAL_REPLY = 0x8001;
    public static final int REGISTER_REPLY = 0x8100;

    private Jt808Peek() {
    }

    /**
     * @param body 消息体（不含校验码）
     */
    public record Frame(int messageId, int serialNo, String phone, int version, byte[] body) {
    }

    /** 通用应答：回复的是哪条消息、结果（0 成功 1 失败 2 消息有误 3 不支持）。 */
    public record GeneralReply(int replySerialNo, int replyMessageId, int result) {
    }

    public static Optional<Frame> parse(String hex) {
        if (hex == null || hex.length() < 26) {
            return Optional.empty();
        }
        try {
            byte[] data = unescape(HexFormat.of().parseHex(hex.replaceAll("\\s", "")));
            if (data.length < 13) {
                return Optional.empty();
            }
            ByteBuf buf = Unpooled.wrappedBuffer(data, 0, data.length - 1);
            Jt808Header h = Jt808Header.read(buf);
            byte[] body = new byte[buf.readableBytes()];
            buf.readBytes(body);
            return Optional.of(new Frame(h.getMsgId(), h.getSerialNo(), h.getPhone(),
                    h.getVersion() == null ? 0 : h.getVersion().year(), body));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public static Optional<GeneralReply> generalReply(Frame f) {
        if (f.messageId() != PLATFORM_GENERAL_REPLY && f.messageId() != 0x0001 || f.body().length < 5) {
            return Optional.empty();
        }
        try {
            GeneralResponse r = GeneralResponse.decode(Unpooled.wrappedBuffer(f.body()), null);
            return Optional.of(new GeneralReply(r.getReplySerialNo(), r.getReplyMsgId(), r.getResult()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** 0x8100 注册应答的结果：0 成功 1 车辆已被注册 2 无该车辆 3 终端已被注册 4 无该终端。 */
    public static Optional<Integer> registerResult(Frame f) {
        if (f.messageId() != REGISTER_REPLY || f.body().length < 3) {
            return Optional.empty();
        }
        try {
            return Optional.of(RegisterResponse.decode(Unpooled.wrappedBuffer(f.body()), null).getResult());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** 去掉首尾 7E，7D 02 → 7E，7D 01 → 7D。 */
    static byte[] unescape(byte[] frame) {
        int start = frame.length > 0 && frame[0] == 0x7E ? 1 : 0;
        int end = frame.length > 1 && frame[frame.length - 1] == 0x7E ? frame.length - 1 : frame.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(end - start);
        for (int i = start; i < end; i++) {
            if (frame[i] == 0x7D && i + 1 < end) {
                byte next = frame[++i];
                out.write(next == 0x02 ? 0x7E : next == 0x01 ? 0x7D : next);
            } else {
                out.write(frame[i]);
            }
        }
        return out.toByteArray();
    }
}
