package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.ViewerLease;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.io.IOException;
import java.util.function.Function;

/**
 * 浏览器拉流：HTTP-FLV 视频和随路声音，走 Web 端口。
 * <p>
 * 这两个地址不走登录认证（平台放行 {@code /media/**}），凭播放令牌访问。响应是不限时的异步流：
 * 请求线程马上释放，数据由每个观看者自己的虚拟线程写出（见 {@link ChunkPump}），
 * 连接断开或流关闭时归还观看名额，最后一个人走后由 {@link StreamManager} 按宽限期关流。
 */
@Slf4j
@Tag(name = "视频播放", description = "HTTP-FLV 拉流，凭播放令牌访问，不需要登录")
@RestController
@RequestMapping("/media/live")
@ConditionalOnHubRole(HubRole.MEDIA)
@RequiredArgsConstructor
public class PlayController {

    private static final MediaType FLV = MediaType.parseMediaType("video/x-flv");

    private final StreamManager streams;
    private final PlayTokenService tokens;
    private final MediaProperties props;

    @Operation(summary = "拉取 FLV 视频流", description = "mpegts.js / flv.js 直接播放；先补发序列头和最近一组画面，秒开")
    @GetMapping("/{streamId}.flv")
    public ResponseEntity<ResponseBodyEmitter> flv(@Parameter(description = "流标识") @PathVariable String streamId,
                                                   @RequestParam(defaultValue = "") String token,
                                                   HttpServletRequest request) {
        StreamId id = authorize(streamId, token);
        return stream(FLV, "flv " + id + " " + request.getRemoteAddr(),
                pump -> streams.attachViewer(id, pump));
    }

    @Operation(summary = "拉取随路声音", description = "分块格式：1 字节类型（1 PCM 16 位 8000Hz / 2 AAC）+ 3 字节长度 + 数据；"
            + "G.711、ADPCM 已在服务端解成 PCM，页面用 WebAudio 播放")
    @GetMapping("/{streamId}.audio")
    public ResponseEntity<ResponseBodyEmitter> audio(@Parameter(description = "流标识") @PathVariable String streamId,
                                                     @RequestParam(defaultValue = "") String token,
                                                     HttpServletRequest request) {
        StreamId id = authorize(streamId, token);
        return stream(MediaType.APPLICATION_OCTET_STREAM, "audio " + id + " " + request.getRemoteAddr(),
                pump -> streams.attachListener(id, pump));
    }

    private StreamId authorize(String streamId, String token) {
        StreamId id = StreamId.parse(streamId);
        if (!tokens.verify(id, PlayTokenService.Scope.PLAY, token)) {
            throw new BizException(MediaError.TOKEN_INVALID);
        }
        return id;
    }

    private ResponseEntity<ResponseBodyEmitter> stream(MediaType type, String name,
                                                       Function<ChunkPump, ViewerLease> attach) {
        // 超时 0：不限时，直播流要一直开着；Servlet 规范里 0 及以下表示永不超时
        ResponseBodyEmitter emitter = new ResponseBodyEmitter(0L);
        ChunkPump pump = new ChunkPump(name, new EmitterSink(emitter), props.getViewerBuffer().toBytes(), true);
        ViewerLease lease = attach.apply(pump);
        emitter.onCompletion(pump::close);
        emitter.onTimeout(pump::close);
        emitter.onError(e -> pump.close());
        pump.start(lease::close);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(type);
        headers.setCacheControl(CacheControl.noStore());
        headers.setAccessControlAllowOrigin("*");
        // 经 Nginx 转发时不要缓冲，否则首屏要等缓冲区满
        headers.set("X-Accel-Buffering", "no");
        return ResponseEntity.ok().headers(headers).body(emitter);
    }

    /** 媒体节点可能单独部署、没有平台的全局异常处理，这里自己转成统一结构。 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> onError(BizException e) {
        log.debug("拉流被拒绝：{}", e.getMessage());
        return ResponseEntity.status(e.getError().httpStatus()).body(ApiResponse.fail(e.getError(), e.getMessage()));
    }

    /** 写到 Servlet 异步响应。在观看者自己的虚拟线程上调用，阻塞无妨。 */
    private record EmitterSink(ResponseBodyEmitter emitter) implements ChunkPump.ChunkSink {
        @Override
        public void write(byte[] data) throws IOException {
            emitter.send(data, MediaType.APPLICATION_OCTET_STREAM);
        }

        @Override
        public void close() {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // 对端已断开时响应已经结束
            }
        }
    }
}
