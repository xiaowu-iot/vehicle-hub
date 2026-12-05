package io.github.xiaowuiot.vehicle.media.stream;

/**
 * 实时视频码流：主码流清晰、流量大；子码流适合多画面监控。
 */
public enum StreamType {
    MAIN(0), SUB(1);

    private final int code;

    StreamType(int code) {
        this.code = code;
    }

    /** 0x9101 里的取值。 */
    public int code() {
        return code;
    }
}
