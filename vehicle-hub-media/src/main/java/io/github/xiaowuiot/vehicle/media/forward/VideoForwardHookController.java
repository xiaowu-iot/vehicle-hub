package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.HookEvent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Supplier;

/**
 * ZLMediaKit 的 HTTP 回调（config.ini 里 [hook] 指向这里）。路径在 {@code /media/**} 下，不走登录认证，
 * 凭地址里的 {@code secret}（回调密钥）和可选的来源 IP 白名单认证：认证不过一律 403，什么都不做——
 * 匿名请求不能让终端开流。应答格式按 ZLMediaKit 的约定（HTTP 200 + JSON，code 0 放行）。
 */
@Tag(name = "视频转发回调", description = "给 ZLMediaKit 调用，不是给人调用的接口")
@Slf4j
@RestController
@RequestMapping(ForwardUrls.HOOK_PATH)
@ConditionalOnHubRole(HubRole.MEDIA)
@RequiredArgsConstructor
public class VideoForwardHookController {

    private final ForwardHooks hooks;

    @Operation(summary = "on_play：播放鉴权", description = "校验播放地址里的转发令牌")
    @PostMapping("on_play")
    public ResponseEntity<?> onPlay(@Parameter(description = "回调密钥") @RequestParam(required = false) String secret,
                                    @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_play", () -> hooks.onPlay(event));
    }

    @Operation(summary = "on_stream_not_found：流不存在", description = "令牌有效时让终端开流并转推到 ZLMediaKit")
    @PostMapping("on_stream_not_found")
    public ResponseEntity<?> onStreamNotFound(@RequestParam(required = false) String secret,
                                              @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_stream_not_found", () -> hooks.onStreamNotFound(event));
    }

    @Operation(summary = "on_stream_none_reader：没人观看", description = "平台持有的流宽限期后停推")
    @PostMapping("on_stream_none_reader")
    public ResponseEntity<?> onNoneReader(@RequestParam(required = false) String secret,
                                          @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_stream_none_reader", () -> hooks.onNoneReader(event));
    }

    @Operation(summary = "on_publish：推流鉴权", description = "平台应用名下只接受带推流签名的推流")
    @PostMapping("on_publish")
    public ResponseEntity<?> onPublish(@RequestParam(required = false) String secret,
                                       @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_publish", () -> hooks.onPublish(event));
    }

    private ResponseEntity<?> guarded(String secret, HttpServletRequest request, String hook, Supplier<?> handler) {
        if (!hooks.authenticated(secret, request.getRemoteAddr())) {
            log.warn("视频转发：拒绝来自 {} 的 {} 回调，回调密钥或来源 IP 不对", request.getRemoteAddr(), hook);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ForwardHooks.Reply(403, "forbidden"));
        }
        return ResponseEntity.ok(handler.get());
    }
}
