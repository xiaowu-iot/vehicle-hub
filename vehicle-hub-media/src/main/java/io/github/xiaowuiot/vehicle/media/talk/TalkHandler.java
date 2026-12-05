package io.github.xiaowuiot.vehicle.media.talk;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对讲 WebSocket {@code /media/talk/{streamId}?token=…}。握手时校验对讲令牌（只有对讲接口签发的才行，
 * 签发时已检查 {@code video:talk} 权限），之后的收发交给 {@link TalkPeer}。
 */
@Slf4j
@RequiredArgsConstructor
public class TalkHandler extends AbstractWebSocketHandler implements HandshakeInterceptor {

    private static final String STREAM = "vh.media.talk.stream";

    private final StreamManager streams;
    private final PlayTokenService tokens;
    private final MediaProperties props;
    private final Map<String, TalkPeer> peers = new ConcurrentHashMap<>();

    // ---------------- 握手 ----------------

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        var uri = UriComponentsBuilder.fromUri(request.getURI()).build();
        var segments = uri.getPathSegments();
        String token = uri.getQueryParams().getFirst("token");
        try {
            StreamId id = StreamId.parse(segments.isEmpty() ? null : segments.getLast());
            if (tokens.verify(id, PlayTokenService.Scope.TALK, token)) {
                attributes.put(STREAM, id);
                return true;
            }
        } catch (BizException e) {
            log.debug("对讲地址不正确：{}", request.getURI().getPath());
        }
        response.setStatusCode(HttpStatus.FORBIDDEN);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                               Exception exception) {
    }

    // ---------------- 会话 ----------------

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        StreamId id = (StreamId) session.getAttributes().get(STREAM);
        TalkPeer peer = new TalkPeer(session, id, props.getTalk().getCodec(), props.getTalk().isHisiHeader());
        try {
            peer.start(streams, props.getViewerBuffer().toBytes());
        } catch (BizException e) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason(e.getMessage()));
            return;
        }
        peers.put(session.getId(), peer);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        TalkPeer peer = peers.get(session.getId());
        if (peer != null) {
            peer.onPcm(message.getPayload());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // 浏览器心跳，忽略
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws IOException {
        log.debug("对讲连接异常：{}", exception.toString());
        session.close(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        TalkPeer peer = peers.remove(session.getId());
        if (peer != null) {
            peer.stop();
        }
    }

    /** 浏览器一次可能发很大一块：按片段处理，不受容器消息缓冲大小限制。 */
    @Override
    public boolean supportsPartialMessages() {
        return true;
    }
}
