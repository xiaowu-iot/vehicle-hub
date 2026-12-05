package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.video.VideoForwarding.ForwardPlay;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.ApplyResult;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.SessionView;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.SettingsView;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.TestRequest;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.TestResult;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.UrlRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 视频转发的后台接口：设置（保存走通用的 PUT /api/v1/settings）、测试 ZLMediaKit、写回调配置、签发地址、当前转发。
 */
@Tag(name = "视频转发", description = "经 ZLMediaKit 把实时视频以 HTTP-FLV、HLS、RTSP、RTMP、WebRTC 转发给第三方")
@RestController
@RequestMapping("/api/v1/video/forward")
@ConditionalOnHubRole(HubRole.MEDIA)
@RequiredArgsConstructor
public class VideoForwardController {

    private final ForwardService forward;

    @Operation(summary = "当前设置", description = "系统设置 + 配置文件默认值合并后的结果；密钥只返回是否已配置")
    @PreAuthorize("hasAuthority('setting:manage')")
    @GetMapping("/settings")
    public ApiResponse<SettingsView> settings() {
        return ApiResponse.ok(forward.settingsView());
    }

    @Operation(summary = "测试 ZLMediaKit 连接", description = "调 getServerConfig，并检查回调相关配置；不填的项用已保存的设置")
    @PreAuthorize("hasAuthority('setting:manage')")
    @PostMapping("/test")
    public ApiResponse<TestResult> test(@RequestBody(required = false) TestRequest request) {
        return ApiResponse.ok(forward.test(request));
    }

    @Operation(summary = "把回调配置写入 ZLMediaKit", description = "调 setServerConfig：打开 hook.enable，四个回调指向平台")
    @PreAuthorize("hasAuthority('setting:manage')")
    @PostMapping("/apply-hooks")
    public ApiResponse<ApplyResult> applyHooks() {
        return ApiResponse.ok(forward.applyHooks());
    }

    @Operation(summary = "签发播放地址", description = "和开放接口 /open/v1/video/urls 返回的一样，后台预览、交给第三方用")
    @PreAuthorize("hasAuthority('video:live')")
    @PostMapping("/urls")
    public ApiResponse<ForwardPlay> urls(@Valid @RequestBody UrlRequest request) {
        return ApiResponse.ok(forward.issue(request.vehicleId(), request.terminalId(), request.channel()));
    }

    @Operation(summary = "正在转发的流", description = "第三方在 ZLMediaKit 上看着的流、持有到期时间、推流状态")
    @PreAuthorize("hasAuthority('video:live')")
    @GetMapping("/sessions")
    public ApiResponse<List<SessionView>> sessions() {
        return ApiResponse.ok(forward.sessions());
    }
}
