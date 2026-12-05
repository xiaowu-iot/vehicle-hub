package io.github.xiaowuiot.vehicle.media.talk;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 对讲 WebSocket 的注册。{@code vh.media.talk.enabled=false} 时整个不装配，握手地址 404。
 * 来源不限：WebSocket 不受同源策略保护，但对讲凭短期令牌访问，令牌只能由登录用户经接口拿到。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@ConditionalOnHubRole(HubRole.MEDIA)
@ConditionalOnProperty(prefix = "vh.media.talk", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TalkWebSocketConfiguration implements WebSocketConfigurer {

    private final TalkHandler handler;

    public TalkWebSocketConfiguration(StreamManager streams, PlayTokenService tokens, MediaProperties props) {
        this.handler = new TalkHandler(streams, tokens, props);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/media/talk/*")
                .addInterceptors(handler)
                .setAllowedOriginPatterns("*");
    }
}
