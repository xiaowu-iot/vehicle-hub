package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.ViewerLease;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket 上的 FLV：{@code /media/ws/{streamId}.flv?token=…}，内容和 HTTP-FLV 完全一样（序列头、最近一组画面、
 * 之后的实时数据），每个二进制消息是一段 FLV 字节流，mpegts.js 用 ws:// 地址直接播放。
 * <p>
 * 为什么要有它：浏览器对同一主机最多同时开 6 个 HTTP/1.1 连接，HTTP-FLV 是一直不结束的请求，
 * 9 画面、16 画面时后面的请求会排队，排到时令牌可能已过期、流已被判成没人看；WebSocket 不占这个名额。
 * <p>
 * 握手时校验播放令牌，之后和 HTTP-FLV 一样：一个观看者一个 {@link ChunkPump}（自己的虚拟线程发送，慢的只影响自己），
 * 连接断开时归还观看名额。
 */
@Slf4j
public class FlvWebSocketHandler extends AbstractWebSocketHandler implements HandshakeInterceptor {

    public static final String PATH = "/media/ws/";
    private static final String STREAM = "vh.media.flv.stream";
    private static final String SUFFIX = ".flv";

    private final StreamManager streams;
    private final PlayTokenService tokens;
    private final MediaProperties props;
    private final Map<String, ChunkPump> pumps = new ConcurrentHashMap<>();

    public FlvWebSocketHandler(StreamManager streams, PlayTokenService tokens, MediaProperties props) {
        this.streams = streams;
        this.tokens = tokens;
        this.props = props;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        var uri = UriComponentsBuilder.fromUri(request.getURI()).build();
        var segments = uri.getPathSegments();
        String last = segments.isEmpty() ? "" : segments.getLast();
        String token = uri.getQueryParams().getFirst("token");
        try {
            StreamId id = StreamId.parse(last.endsWith(SUFFIX) ? last.substring(0, last.length() - SUFFIX.length())
                    : last);
            if (tokens.verify(id, PlayTokenService.Scope.PLAY, token)) {
                attributes.put(STREAM, id);
                return true;
            }
        } catch (BizException e) {
            log.debug("WS-FLV 地址不正确：{}", request.getURI().getPath());
        }
        response.setStatusCode(HttpStatus.FORBIDDEN);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                               Exception exception) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        StreamId id = (StreamId) session.getAttributes().get(STREAM);
        ChunkPump pump = new ChunkPump("ws-flv " + id + " " + session.getRemoteAddress(), new SessionSink(session),
                props.getViewerBuffer().toBytes(), true);
        ViewerLease lease;
        try {
            lease = streams.attachViewer(id, pump);
        } catch (BizException e) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason(e.getMessage()));
            return;
        }
        pumps.put(session.getId(), pump);
        pump.start(lease::close);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws IOException {
        log.debug("WS-FLV 连接异常：{}", exception.toString());
        session.close(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ChunkPump pump = pumps.remove(session.getId());
        if (pump != null) {
            pump.close();
        }
    }

    /** 只在观看者自己的发送线程上调用（ChunkPump 保证单线程写），不会并发发送。 */
    private record SessionSink(WebSocketSession session) implements ChunkPump.ChunkSink {
        @Override
        public void write(byte[] data) throws IOException {
            if (!session.isOpen()) {
                throw new IOException("WebSocket 已关闭");
            }
            session.sendMessage(new BinaryMessage(data));
        }

        @Override
        public void close() {
            try {
                session.close();
            } catch (IOException | RuntimeException ignored) {
                // 对端已断开
            }
        }
    }
}
