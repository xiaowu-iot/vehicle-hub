package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.media.relay.RtmpRelayListener.RelayStatus;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 视频转发后台接口的请求和响应体。
 */
public final class ForwardDtos {

    private ForwardDtos() {
    }

    /**
     * 当前生效的设置（系统设置 + 配置文件默认值）。两个密钥只告诉有没有配置，不回传原文。
     *
     * @param runtimeSettings 本节点能不能在页面上改设置（启用了平台角色）；否则只能改配置文件
     * @param hookUrls        要写进 ZLMediaKit [hook] 的回调地址，回调密钥用 *** 代替；没配置平台地址时为空
     */
    public record SettingsView(boolean enabled, String apiUrl, boolean apiSecretSet, boolean hookSecretSet,
                               String hookAllowedIps, String hookBaseUrl, String app, String pushUrl,
                               List<String> formats, String httpBaseUrl, String rtspBaseUrl, String rtmpBaseUrl,
                               StreamType streamType, boolean audio, long graceSeconds, long tokenTtlMinutes,
                               Map<String, String> hookUrls, boolean runtimeSettings) {
    }

    @Schema(description = "测试连接；不填的项用已保存的设置（保存前可以先试）")
    public record TestRequest(String apiUrl, String apiSecret) {
    }

    /**
     * @param ok            接口是否连得通、密钥是否正确
     * @param message       失败原因
     * @param mediaServerId ZLMediaKit 的 general.mediaServerId
     * @param checks        关键配置项的检查结果
     */
    public record TestResult(boolean ok, String message, String mediaServerId, List<Check> checks) {
    }

    /**
     * 一项 ZLMediaKit 配置的检查。
     *
     * @param value    当前值（回调地址里的密钥已遮掉）
     * @param required 不满足时转发不能工作；false 表示建议项
     * @param hint     不满足时怎么改
     */
    public record Check(String key, String value, boolean ok, boolean required, String hint) {
    }

    /** @param changed ZLMediaKit 实际改动的配置项数 */
    public record ApplyResult(int changed, List<Check> checks) {
    }

    @Schema(description = "签发播放地址：车辆 ID 和终端号二选一，车辆优先")
    public record UrlRequest(Long vehicleId, String terminalId,
                             @Schema(example = "1") @NotNull @Min(1) @Max(255) Integer channel) {
    }

    /**
     * 正在转发的一路流。
     *
     * @param stream     ZLMediaKit 上的流名
     * @param holdUntil  持有到期时间，到期后确认没人看就停
     * @param publishing 终端是否在推
     * @param viewers    这路流的观看名额占用（含平台里的观看者和转发本身）
     * @param relay      推给 ZLMediaKit 的状态
     */
    public record SessionView(String streamId, String terminalId, int channel, String stream, Instant since,
                              Instant holdUntil, boolean publishing, int viewers, RelayStatus relay) {
    }
}
