package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.HookEvent;
import io.github.xiaowuiot.vehicle.media.gb28181.GbHooks;
import io.github.xiaowuiot.vehicle.media.gb28181.GbHooks.RtpTimeoutEvent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * ZLMediaKit 的 HTTP 回调（config.ini 里 [hook] 指向这里）。路径在 {@code /media/**} 下，不走登录认证，
 * 凭地址里的 {@code secret}（回调密钥）和可选的来源 IP 白名单认证：认证不过一律 403，什么都不做——
 * 匿名请求不能让终端开流。应答格式按 ZLMediaKit 的约定（HTTP 200 + JSON，code 0 放行）。
 * <p>
 * 按应用名分流：国标的应用名（默认 rtp）交给 {@link GbHooks}，其余交给视频转发的 {@link ForwardHooks}。
 */
@Tag(name = "视频转发回调", description = "给 ZLMediaKit 调用，不是给人调用的接口")
@Slf4j
@RestController
@RequestMapping(ForwardUrls.HOOK_PATH)
@ConditionalOnHubRole(HubRole.MEDIA)
public class VideoForwardHookController {

    private final ForwardHooks hooks;
    private final ObjectProvider<GbHooks> gb;

    public VideoForwardHookController(ForwardHooks hooks, ObjectProvider<GbHooks> gb) {
        this.hooks = hooks;
        this.gb = gb;
    }

    @Operation(summary = "on_play：播放鉴权", description = "校验播放地址里的令牌")
    @PostMapping("on_play")
    public ResponseEntity<?> onPlay(@Parameter(description = "回调密钥") @RequestParam(required = false) String secret,
                                    @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_play", () -> route(event, hooks::onPlay, g -> g.onPlay(event)));
    }

    @Operation(summary = "on_stream_not_found：流不存在", description = "令牌有效时让终端开流（1078 下发 0x9101，国标发 INVITE）")
    @PostMapping("on_stream_not_found")
    public ResponseEntity<?> onStreamNotFound(@RequestParam(required = false) String secret,
                                              @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_stream_not_found",
                () -> route(event, hooks::onStreamNotFound, g -> g.onStreamNotFound(event)));
    }

    @Operation(summary = "on_stream_none_reader：没人观看", description = "平台持有的流宽限期后停推 / BYE")
    @PostMapping("on_stream_none_reader")
    public ResponseEntity<?> onNoneReader(@RequestParam(required = false) String secret,
                                          @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_stream_none_reader",
                () -> route(event, hooks::onNoneReader, g -> g.onNoneReader(event)));
    }

    @Operation(summary = "on_publish：推流鉴权", description = "平台应用名下只接受平台自己的推流")
    @PostMapping("on_publish")
    public ResponseEntity<?> onPublish(@RequestParam(required = false) String secret,
                                       @RequestBody HookEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_publish", () -> route(event, hooks::onPublish, g -> g.onPublish(event)));
    }

    @Operation(summary = "on_rtp_server_timeout：国标收流超时", description = "设备点播后不推流或推一半断了，平台 BYE 并清理")
    @PostMapping("on_rtp_server_timeout")
    public ResponseEntity<?> onRtpServerTimeout(@RequestParam(required = false) String secret,
                                                @RequestBody RtpTimeoutEvent event, HttpServletRequest request) {
        return guarded(secret, request, "on_rtp_server_timeout", () -> {
            GbHooks g = gb.getIfAvailable();
            return g == null ? ForwardHooks.Reply.ok() : g.onRtpServerTimeout(event);
        });
    }

    private Object route(HookEvent event, Function<HookEvent, ?> forward, Function<GbHooks, ?> gbHandler) {
        GbHooks g = gb.getIfAvailable();
        return g != null && g.handles(event.app()) ? gbHandler.apply(g) : forward.apply(event);
    }

    private ResponseEntity<?> guarded(String secret, HttpServletRequest request, String hook, Supplier<?> handler) {
        if (!hooks.authenticated(secret, request.getRemoteAddr())) {
            log.warn("视频转发：拒绝来自 {} 的 {} 回调，回调密钥或来源 IP 不对", request.getRemoteAddr(), hook);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ForwardHooks.Reply(403, "forbidden"));
        }
        return ResponseEntity.ok(handler.get());
    }
}
