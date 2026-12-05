package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.time.Instant;
import java.util.Objects;

/**
 * 一路流是怎么请求来的。决定下发哪条开流 / 关流指令、同一路流再次请求时是共用还是替换。
 * 新的用途（比如监听、中心广播）加一个 record，{@link StreamSignaling} 里的 switch 会提示补上指令。
 */
public sealed interface StreamSpec {

    String terminalId();

    int channel();

    StreamId streamId();

    /** 用途名称，展示和日志用。 */
    String purpose();

    /**
     * 实时音视频（0x9101，数据类型 0 音视频 / 1 视频）。同一通道多人观看共用一路，码流和声音以第一个人请求的为准。
     */
    record Live(String terminalId, int channel, StreamType streamType, boolean audio) implements StreamSpec {
        public Live {
            Objects.requireNonNull(streamType, "streamType");
        }

        public StreamId streamId() {
            return StreamId.live(terminalId, channel);
        }

        public String purpose() {
            return Messages.get("media.purpose.live");
        }
    }

    /** 双向对讲（0x9101，数据类型 2），走对讲通道的实时流。 */
    record Talk(String terminalId, int channel) implements StreamSpec {
        public StreamId streamId() {
            return StreamId.live(terminalId, channel);
        }

        public String purpose() {
            return Messages.get("media.purpose.talk");
        }
    }

    /**
     * 录像回放（0x9201）。同一通道再次请求回放会替换正在放的那一段（终端一个通道同时只能回放一段）。
     *
     * @param mediaType   0 音视频 1 音频 2 视频 3 视频或音视频
     * @param streamType  0 主或子码流 1 主码流 2 子码流
     * @param storageType 0 主或灾备存储器 1 主存储器 2 灾备存储器
     * @param playMode    0 正常 1 快进 2 关键帧快退 3 关键帧播放 4 单帧上传
     * @param speed       快进快退倍数 0 无效 1~5 对应 1/2/4/8/16 倍
     */
    record Playback(String terminalId, int channel, int mediaType, int streamType, int storageType, int playMode,
                    int speed, Instant start, Instant end) implements StreamSpec {
        public Playback {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
        }

        public StreamId streamId() {
            return StreamId.playback(terminalId, channel);
        }

        public String purpose() {
            return Messages.get("media.purpose.playback");
        }
    }
}
