package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.gb28181.GbPlayService.GbPlayView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 国标通道的实时视频：签发 ZLMediaKit 上的播放地址（浏览器直接连 ZLMediaKit 播放），查看正在点播的流。
 * 停止不用调接口：播放器关掉后 ZLMediaKit 回调平台，宽限期后自动 BYE。
 */
@Tag(name = "国标视频", description = "GB/T 28181 通道的实时点播（媒体由 ZLMediaKit 收流、分发）")
@RestController
@RequestMapping("/api/v1/video/gb28181")
@ConditionalOnHubRole(HubRole.MEDIA)
@ConditionalOnProperty(prefix = "vh.media.gb28181", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class GbVideoController {

    private final GbPlayService plays;

    /**
     * @param channelId 通道编码，设备本身就是摄像机时可以不填（等于设备编码）
     */
    public record PlayRequest(
            @Schema(description = "国标设备编码") @NotBlank @Pattern(regexp = "[0-9A-Za-z]{1,32}") String deviceId,
            @Schema(description = "通道编码") @Pattern(regexp = "[0-9A-Za-z]{0,32}") String channelId) {
    }

    @Operation(summary = "播放地址", description = "返回 ZLMediaKit 上的 HTTP-FLV 地址（带令牌）；打开地址时平台才向设备发 INVITE")
    @PreAuthorize("hasAuthority('video:live')")
    @PostMapping("/play")
    public ApiResponse<GbPlayView> play(@Valid @RequestBody PlayRequest request) {
        return ApiResponse.ok(plays.play(request.deviceId(), request.channelId()));
    }

    @Operation(summary = "点播设置", description = "「国标接入」页面用：生效的收流地址、推流方式、应用名，ZLMediaKit 是否已配置好")
    @PreAuthorize("hasAuthority('setting:manage')")
    @GetMapping("/settings")
    public ApiResponse<GbPlayService.MediaSettingsView> settings() {
        return ApiResponse.ok(plays.settingsView());
    }

    @Operation(summary = "正在点播的流", description = "设备、通道、ZLMediaKit 收流端口、SSRC、持有到期时间")
    @PreAuthorize("hasAuthority('video:live')")
    @GetMapping("/sessions")
    public ApiResponse<List<GbPlayManager.PlayView>> sessions() {
        return ApiResponse.ok(plays.plays());
    }
}
