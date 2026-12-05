package io.github.xiaowuiot.vehicle.media.forward;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * 转发给第三方的播放格式，地址规则按 ZLMediaKit 的「播放 url 规则」（关闭虚拟主机时）：
 * <pre>
 * FLV     http(s)://主机/应用/流.live.flv
 * WS_FLV  ws(s)://主机/应用/流.live.flv
 * HLS     http(s)://主机/应用/流/hls.m3u8
 * FMP4    http(s)://主机/应用/流.live.mp4
 * TS      http(s)://主机/应用/流.live.ts
 * RTSP    rtsp(s)://主机[:端口]/应用/流
 * RTMP    rtmp(s)://主机[:端口]/应用/流
 * WEBRTC  http(s)://主机/index/api/webrtc?app=应用&stream=流&type=play（POST 本端 SDP，返回应答 SDP）
 * </pre>
 */
public enum ForwardFormat {

    FLV("flv", Base.HTTP),
    WS_FLV("ws-flv", Base.HTTP),
    HLS("hls", Base.HTTP),
    FMP4("fmp4", Base.HTTP),
    TS("ts", Base.HTTP),
    RTSP("rtsp", Base.RTSP),
    RTMP("rtmp", Base.RTMP),
    WEBRTC("webrtc", Base.HTTP);

    /** 地址前缀取哪一项设置。 */
    public enum Base {
        HTTP, RTSP, RTMP
    }

    /** 返回给第三方的 JSON 键。 */
    private final String key;
    private final Base base;

    ForwardFormat(String key, Base base) {
        this.key = key;
        this.base = base;
    }

    public String key() {
        return key;
    }

    public Base base() {
        return base;
    }

    public static Optional<ForwardFormat> parse(String name) {
        String n = name == null ? "" : name.strip().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(f -> f.name().equals(n)).findFirst();
    }
}
