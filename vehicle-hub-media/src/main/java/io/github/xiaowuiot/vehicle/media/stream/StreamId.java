package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.common.CommonError;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.MediaError;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 流标识 {@code {终端号}-{通道}-{live|playback}}，例如 {@code 13800138000-1-live}。
 * <p>
 * 出现在播放地址、令牌签名和 RTMP 转推地址里，所以只允许字母数字，不会被路径穿越或 URL 编码搞乱。
 * 同一终端同一通道的实时和回放是两路流；对讲走对讲通道的实时流。
 *
 * @param terminalId 终端号（平台登记的写法，原样保留）
 * @param channel    逻辑通道号 0~255
 * @param kind       实时 / 回放
 */
public record StreamId(String terminalId, int channel, Kind kind) {

    private static final Pattern TERMINAL = Pattern.compile("[0-9A-Za-z]{1,32}");
    private static final Pattern FORMAT = Pattern.compile("([0-9A-Za-z]{1,32})-(\\d{1,3})-(live|playback)");

    public StreamId {
        if (terminalId == null || !TERMINAL.matcher(terminalId).matches()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.stream.terminalInvalid", terminalId);
        }
        if (channel < 0 || channel > 255) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.stream.channelRange", String.valueOf(channel));
        }
        if (kind == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.stream.kindMissing");
        }
    }

    public static StreamId live(String terminalId, int channel) {
        return new StreamId(terminalId, channel, Kind.LIVE);
    }

    public static StreamId playback(String terminalId, int channel) {
        return new StreamId(terminalId, channel, Kind.PLAYBACK);
    }

    public static StreamId parse(String text) {
        var m = text == null ? null : FORMAT.matcher(text);
        if (m == null || !m.matches()) {
            throw BizException.i18n(MediaError.BAD_STREAM_ID, "media.stream.idInvalid", text);
        }
        return new StreamId(m.group(1), Integer.parseInt(m.group(2)), Kind.valueOf(m.group(3).toUpperCase(Locale.ROOT)));
    }

    /** 和终端推流包里的 SIM 卡号比较用：去掉前导 0（BCD 补位的 0 和平台登记的写法可能不一致）。 */
    public String terminalKey() {
        return normalize(terminalId);
    }

    public static String normalize(String terminalId) {
        int i = 0;
        while (i < terminalId.length() - 1 && terminalId.charAt(i) == '0') {
            i++;
        }
        return terminalId.substring(i);
    }

    @Override
    public String toString() {
        return terminalId + "-" + channel + "-" + kind.code;
    }

    public enum Kind {
        LIVE("live"), PLAYBACK("playback");

        private final String code;

        Kind(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
