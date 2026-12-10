package io.github.xiaowuiot.vehicle.media.video;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.PlayView;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.Recording;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.StreamStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 实时视频、录像回放、双向对讲、流状态。需要登录；数据权限按终端 / 车辆检查。
 */
@Tag(name = "视频", description = "JT/T 1078 实时视频、录像回放、双向对讲")
@RestController
@RequestMapping("/api/v1/video")
@ConditionalOnHubRole(HubRole.MEDIA)
@RequiredArgsConstructor
public class VideoController {

    private final VideoService video;

    @Operation(summary = "开始观看实时视频", description = "第一个人看时下发 0x9101，之后多人共用一路；返回带令牌的 HTTP-FLV 地址")
    @PreAuthorize("hasAuthority('video:live')")
    @PostMapping("/live")
    public ApiResponse<PlayView> live(@Valid @RequestBody VideoDtos.LiveRequest request) {
        return ApiResponse.ok(video.live(request));
    }

    @Operation(summary = "停止观看", description = "没有人在看时立即下发 0x9102 关流；还有人在看则等最后一个人离开后按宽限期关流")
    @PreAuthorize("hasAuthority('video:live') or hasAuthority('video:playback')")
    @DeleteMapping("/live/{streamId}")
    public ApiResponse<Map<String, Integer>> stop(@Parameter(description = "流标识") @PathVariable String streamId) {
        return ApiResponse.ok(Map.of("viewers", video.stop(streamId)));
    }

    @Operation(summary = "开始双向对讲", description = "下发 0x9101（数据类型 2），返回带对讲令牌的 WebSocket 地址；浏览器发 8000Hz 16 位 PCM")
    @PreAuthorize("hasAuthority('video:talk')")
    @PostMapping("/talk")
    public ApiResponse<PlayView> talk(@Valid @RequestBody VideoDtos.TalkRequest request) {
        return ApiResponse.ok(video.talk(request));
    }

    @Operation(summary = "查询终端录像", description = "下发 0x9205，等终端回 0x1205；时间为 ISO-8601")
    @PreAuthorize("hasAuthority('video:playback')")
    @GetMapping("/recordings")
    public ApiResponse<List<Recording>> recordings(
            @RequestParam(required = false) String terminalId,
            @RequestParam(required = false) Long vehicleId,
            @Parameter(description = "通道，0 表示所有通道") @RequestParam(defaultValue = "0") int channel,
            @RequestParam Instant start,
            @RequestParam Instant end,
            @Parameter(description = "报警标志过滤，0 不过滤") @RequestParam(defaultValue = "0") long alarmFlags,
            @Parameter(description = "0 音视频 1 音频 2 视频 3 视频或音视频") @RequestParam(defaultValue = "0") int mediaType,
            @Parameter(description = "0 所有 1 主码流 2 子码流") @RequestParam(defaultValue = "0") int streamType,
            @Parameter(description = "0 所有 1 主存储器 2 灾备存储器") @RequestParam(defaultValue = "0") int storageType) {
        return ApiResponse.ok(video.recordings(terminalId, vehicleId, channel, start, end, alarmFlags, mediaType,
                streamType, storageType));
    }

    @Operation(summary = "开始录像回放", description = "下发 0x9201；同一通道再次回放会替换正在放的那段")
    @PreAuthorize("hasAuthority('video:playback')")
    @PostMapping("/playback")
    public ApiResponse<PlayView> playback(@Valid @RequestBody VideoDtos.PlaybackRequest request) {
        return ApiResponse.ok(video.playback(request));
    }

    @Operation(summary = "回放控制", description = "下发 0x9202：暂停、继续、快进、快退、拖动、结束")
    @PreAuthorize("hasAuthority('video:playback')")
    @PostMapping("/playback/{streamId}/control")
    public ApiResponse<Void> control(@PathVariable String streamId,
                                     @Valid @RequestBody VideoDtos.PlaybackControlRequest request) {
        video.control(streamId, request);
        return ApiResponse.ok();
    }

    @Operation(summary = "云台控制", description = "JT/T 1078 0x9301~0x9306：方向、聚焦、光圈、变倍、雨刷、红外补光。"
            + "按住方向 / 镜头按钮时发动作，松开时发 STOP（0x9301 方向 0）。速度 0~255，默认 128")
    @PreAuthorize("hasAuthority('video:live')")
    @PostMapping("/ptz")
    public ApiResponse<Void> ptz(@Valid @RequestBody VideoDtos.PtzRequest request) {
        video.ptz(request);
        return ApiResponse.ok();
    }

    @Operation(summary = "当前所有流", description = "观看人数、码率、帧率、开始时间、转推状态")
    @PreAuthorize("hasAuthority('video:live') or hasAuthority('video:playback')")
    @GetMapping("/streams")
    public ApiResponse<List<StreamStatus>> streams() {
        return ApiResponse.ok(video.streams());
    }
}
