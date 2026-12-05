package io.github.xiaowuiot.vehicle.media.stream;

/**
 * 推流连接是从哪个端口进来的：决定它能认领哪一类流。
 */
public enum IngestRoute {

    /** 实时和回放共用端口：按「哪一路在等推流」认领。 */
    SHARED,
    LIVE_ONLY,
    PLAYBACK_ONLY;

    public boolean accepts(StreamId.Kind kind) {
        return switch (this) {
            case SHARED -> true;
            case LIVE_ONLY -> kind == StreamId.Kind.LIVE;
            case PLAYBACK_ONLY -> kind == StreamId.Kind.PLAYBACK;
        };
    }
}
