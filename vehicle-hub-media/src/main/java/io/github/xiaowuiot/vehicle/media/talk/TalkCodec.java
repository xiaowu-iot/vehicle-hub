package io.github.xiaowuiot.vehicle.media.talk;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.protocol.jt1078.media.AudioCodec;

/**
 * 对讲下行（平台 → 终端）的声音编码。浏览器发上来的是 16 位小端 PCM（8000 Hz 单声道），这里编成终端要的格式。
 * G.711A、G.711U 用协议库的 {@link AudioCodec}；IMA ADPCM 用本模块的 {@link ImaAdpcmEncoder}：协议库的
 * {@code AudioCodec.pcmToImaAdpcm} 每帧从步长索引 0 重新起步，40ms 一帧时每帧开头都要重新追上信号，
 * 带状态跨帧连续编码的音质明显更好，终端解码也不受影响（每帧头里带着这一帧开始时的状态）。
 */
public enum TalkCodec {

    /** 跟终端上行的格式一致；终端还没发过声音时用 G.711A（终端普遍支持）。 */
    AUTO(-1),
    G711A(Jt1078Packet.PT_G711A),
    G711U(Jt1078Packet.PT_G711U),
    ADPCMA(Jt1078Packet.PT_ADPCMA);

    private final int payloadType;

    TalkCodec(int payloadType) {
        this.payloadType = payloadType;
    }

    /** 一帧 PCM → 一帧编码后的声音。ADPCM 有跨帧状态，每个对讲连接一个实例。 */
    @FunctionalInterface
    public interface Encoder {
        byte[] encode(byte[] pcmLe);
    }

    public int payloadType() {
        if (this == AUTO) {
            throw new IllegalStateException("AUTO 要先 resolve 成具体编码");
        }
        return payloadType;
    }

    /**
     * @param uplinkPayload 终端上行声音的格式名（协议库 {@code MediaStream.audioPayload()}，没收到过是空串）
     */
    public TalkCodec resolve(String uplinkPayload) {
        if (this != AUTO) {
            return this;
        }
        return switch (uplinkPayload == null ? "" : uplinkPayload) {
            case "G.711U" -> G711U;
            case "ADPCMA" -> ADPCMA;
            default -> G711A;
        };
    }

    public Encoder newEncoder() {
        return switch (this) {
            case AUTO -> throw new IllegalStateException("AUTO 要先 resolve 成具体编码");
            case G711A -> AudioCodec::pcmToAlaw;
            case G711U -> AudioCodec::pcmToUlaw;
            case ADPCMA -> new ImaAdpcmEncoder()::encode;
        };
    }
}
