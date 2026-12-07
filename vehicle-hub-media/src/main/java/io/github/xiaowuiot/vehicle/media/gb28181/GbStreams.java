package io.github.xiaowuiot.vehicle.media.gb28181;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 国标流在 ZLMediaKit 上的命名：{@code {设备编码}_{通道编码}}，放在国标的应用名（默认 rtp）下，
 * 和 1078 转发的 {@code live/{终端号}_{通道}} 分开，回调里按应用名分流。
 */
public final class GbStreams {

    /** 编码只允许字母数字：会出现在播放地址和令牌签名里 */
    private static final Pattern ID = Pattern.compile("[0-9A-Za-z]{1,32}");
    private static final Pattern NAME = Pattern.compile("([0-9A-Za-z]{1,32})_([0-9A-Za-z]{1,32})");

    private GbStreams() {
    }

    public record Key(String deviceId, String channelId) {
    }

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    public static String name(String deviceId, String channelId) {
        return deviceId + "_" + channelId;
    }

    public static Optional<Key> parse(String stream) {
        Matcher m = stream == null ? null : NAME.matcher(stream);
        return m != null && m.matches() ? Optional.of(new Key(m.group(1), m.group(2))) : Optional.empty();
    }

    /** 令牌签名对象：应用名/流名 */
    public static String subject(String app, String stream) {
        return app + "/" + stream;
    }
}
