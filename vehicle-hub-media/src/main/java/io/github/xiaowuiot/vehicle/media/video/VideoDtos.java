package io.github.xiaowuiot.vehicle.media.video;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.media.relay.RtmpRelayListener;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

/**
 * 视频接口的请求和响应体。车辆用 terminalId 或 vehicleId 指定（二选一，vehicleId 优先）。
 */
public final class VideoDtos {

    private VideoDtos() {
    }

    @Schema(description = "开始观看实时视频")
    public record LiveRequest(
            @Schema(description = "终端号") String terminalId,
            @Schema(description = "车辆 ID，填了就按车辆绑定的终端") Long vehicleId,
            @Schema(description = "逻辑通道号", example = "1") @NotNull @Min(1) @Max(255) Integer channel,
            @Schema(description = "码流，默认子码流（多画面监控流量小）") StreamType streamType,
            @Schema(description = "是否要声音，默认要") Boolean audio) {
    }

    @Schema(description = "开始双向对讲")
    public record TalkRequest(
            String terminalId,
            Long vehicleId,
            @Schema(description = "对讲通道，默认取配置（一般是 36）") @Min(1) @Max(255) Integer channel) {
    }

    @Schema(description = "开始录像回放，时间为 ISO-8601（如 2026-12-04T08:00:00+08:00）")
    public record PlaybackRequest(
            String terminalId,
            Long vehicleId,
            @NotNull @Min(1) @Max(255) Integer channel,
            @NotNull Instant start,
            @NotNull Instant end,
            @Schema(description = "0 音视频 1 音频 2 视频 3 视频或音视频") @Min(0) @Max(3) Integer mediaType,
            @Schema(description = "0 主或子码流 1 主码流 2 子码流") @Min(0) @Max(2) Integer streamType,
            @Schema(description = "0 主或灾备存储器 1 主存储器 2 灾备存储器") @Min(0) @Max(2) Integer storageType,
            @Schema(description = "0 正常 1 快进 2 关键帧快退 3 关键帧播放 4 单帧上传") @Min(0) @Max(4) Integer playMode,
            @Schema(description = "快进快退倍数：0 无效 1~5 对应 1/2/4/8/16 倍") @Min(0) @Max(5) Integer speed) {
    }

    @Schema(description = "云台控制（JT/T 1078 0x9301~0x9306）")
    public record PtzRequest(
            String terminalId,
            Long vehicleId,
            @Schema(description = "逻辑通道号", example = "5") @NotNull @Min(1) @Max(255) Integer channel,
            @Schema(description = "动作：方向按下时发、松开时发 STOP") @NotNull DeviceCommand.PtzAction action,
            @Schema(description = "转动速度 0~255，默认 128") @Min(0) @Max(255) Integer speed) {
    }

    @Schema(description = "回放控制")
    public record PlaybackControlRequest(
            @NotNull PlaybackAction action,
            @Schema(description = "快进 / 快退倍数 1~5") @Min(0) @Max(5) Integer speed,
            @Schema(description = "拖动到的时间（action=SEEK）") Instant seekTime) {
    }

    /** 回放控制命令（0x9202）。 */
    public enum PlaybackAction {
        START(0), PAUSE(1), STOP(2), FAST_FORWARD(3), REWIND(4), SEEK(5), KEYFRAME(6);

        private final int code;

        PlaybackAction(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    /**
     * 播放信息。
     *
     * @param url       FLV 地址（对讲时是 WebSocket 地址），带令牌；相对路径表示和页面同源
     * @param wsUrl     同一路视频的 WS-FLV 地址（多画面时不占浏览器的 HTTP 连接名额），不提供时为空；对讲时为空
     * @param audioUrl  随路声音地址，没有声音为空
     * @param expiresAt 令牌过期时间（只在建立连接时校验，看到一半过期不会断）
     * @param streaming 终端已经在推（多人共用时为 true，可以秒开）
     * @param relay     开启 RTMP 转推时流媒体服务器上的播放地址
     */
    public record PlayView(String streamId, String terminalId, int channel, String purpose, String url, String wsUrl,
                           String audioUrl,
                           String token, Instant expiresAt, boolean streaming, MediaInfo media,
                           RtmpRelayListener.RelayUrls relay) {
    }

    /**
     * 编码信息。终端还没推上来时编码为空，页面可以稍后从流列表里取。
     *
     * @param streamType 实时：MAIN / SUB；回放：请求时的码流类型
     */
    public record MediaInfo(String videoCodec, String audioCodec, String streamType, boolean audio) {
    }

    /**
     * 一路流的状态。
     *
     * @param phase       阶段：等终端应答 / 等终端推流 / 推流中 / 等终端重连
     * @param viewers     观看人数（含对讲）
     * @param listeners   单独听声音的人数
     * @param bitrateKbps 入流视频码率
     * @param publisher   推流终端地址
     */
    public record StreamStatus(String streamId, String terminalId, int channel, String kind, String purpose,
                               String phase, boolean publishing, int viewers, int listeners, String videoCodec,
                               String audioCodec, long bitrateKbps, double frameRate, long frames, Instant startedAt,
                               String publisher, RtmpRelayListener.RelayStatus relay) {
    }

    /**
     * 终端里的一段录像（0x1205）。
     *
     * @param alarmFlags  报警标志（64 位）
     * @param mediaType   0 音视频 1 音频 2 视频
     * @param streamType  1 主码流 2 子码流
     * @param storageType 1 主存储器 2 灾备存储器
     * @param size        文件大小，字节
     */
    public record Recording(int channel, Instant start, Instant end, long alarmFlags, int mediaType, int streamType,
                            int storageType, long size) {
    }
}
