package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FlvWebSocketHandlerTest {

    final PlayTokenService tokens = new PlayTokenService(new byte[32], Clock.systemUTC(), Duration.ofMinutes(5));
    final FlvWebSocketHandler handler = new FlvWebSocketHandler(null, tokens, new MediaProperties());
    final StreamId id = StreamId.live("13800138007", 3);

    @Test
    void urlsPointToTheWebSocketEndpoint() {
        assertThat(MediaUrls.of("").wsFlv(id, "t+1")).isEqualTo("/media/ws/13800138007-3-live.flv?token=t%2B1");
        assertThat(MediaUrls.of("https://media.example.com/").wsFlv(id, "t"))
                .isEqualTo("wss://media.example.com/media/ws/13800138007-3-live.flv?token=t");
        assertThat(MediaUrls.of("http://10.0.0.1:8086").wsFlv(id, "t"))
                .startsWith("ws://10.0.0.1:8086/media/ws/");
    }

    @Test
    void handshakeRequiresAPlayTokenForThisStream() {
        String play = tokens.issue(id, PlayTokenService.Scope.PLAY).token();
        String talk = tokens.issue(id, PlayTokenService.Scope.TALK).token();
        String other = tokens.issue(StreamId.live("13800138007", 4), PlayTokenService.Scope.PLAY).token();

        Map<String, Object> attrs = new HashMap<>();
        assertThat(handshake(play, attrs).status()).isEqualTo(-1);
        assertThat(attrs).containsValue(id);

        // 对讲令牌、别的通道的令牌、没有令牌都不行
        assertThat(handshake(talk, new HashMap<>()).status()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(handshake(other, new HashMap<>()).status()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(handshake("", new HashMap<>()).status()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    private record Result(boolean accepted, int status) {
    }

    private Result handshake(String token, Map<String, Object> attrs) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/media/ws/" + id + ".flv");
        req.setQueryString("token=" + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        ServletServerHttpResponse response = new ServletServerHttpResponse(resp);
        boolean ok = handler.beforeHandshake(new ServletServerHttpRequest(req), response, handler, attrs);
        return new Result(ok, ok ? -1 : resp.getStatus());
    }
}
