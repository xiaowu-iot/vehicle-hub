package io.github.xiaowuiot.vehicle.platform.realtime;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.PlatformAuthentication;
import io.github.xiaowuiot.vehicle.platform.security.TokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Optional;

/**
 * 注册 {@code /ws/realtime}。浏览器的 WebSocket 不能带 Authorization 头，所以握手时从查询参数
 * {@code ?token=访问令牌} 取 JWT 校验，并要求有 {@code monitor:view} 权限。
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RealtimeConfiguration implements WebSocketConfigurer {

    private final RealtimeHub hub;
    private final TokenService tokens;
    private final JsonMapper json;
    private final PlatformProperties props;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new RealtimeWebSocketHandler(hub, json), "/ws/realtime")
                .addInterceptors(new TokenHandshakeInterceptor())
                .setAllowedOriginPatterns(props.getWeb().getCorsAllowedOrigins().toArray(String[]::new));
    }

    final class TokenHandshakeInterceptor implements HandshakeInterceptor {

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler wsHandler, Map<String, Object> attributes) {
            String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
            Optional<PlatformAuthentication> auth = tokens.authenticate(token);
            if (auth.isEmpty()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            boolean allowed = auth.get().getAuthorities().stream().anyMatch(a -> "monitor:view".equals(a.getAuthority()));
            if (!allowed) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            if (hub.full()) {
                log.warn("WebSocket 连接数已达上限 {}，拒绝新连接", props.getRealtime().getMaxSessions());
                response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                return false;
            }
            AuthPrincipal p = auth.get().getPrincipal();
            attributes.put(RealtimeWebSocketHandler.VIEWER,
                    new RealtimeClient.Viewer(p.userId(), p.username(), p.orgId(), p.superAdmin(), p.sessionId()));
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Exception exception) {
            // 无需处理
        }
    }
}
