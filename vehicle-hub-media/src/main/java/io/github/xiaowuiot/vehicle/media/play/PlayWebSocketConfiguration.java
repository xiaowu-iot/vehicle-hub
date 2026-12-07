package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WS-FLV 拉流的注册。来源不限：凭短期播放令牌访问（和 HTTP-FLV 一样），令牌只能由登录用户经接口拿到。
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@ConditionalOnHubRole(HubRole.MEDIA)
public class PlayWebSocketConfiguration implements WebSocketConfigurer {

    private final FlvWebSocketHandler handler;

    public PlayWebSocketConfiguration(StreamManager streams, PlayTokenService tokens, MediaProperties props) {
        this.handler = new FlvWebSocketHandler(streams, tokens, props);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, FlvWebSocketHandler.PATH + "*")
                .addInterceptors(handler)
                .setAllowedOriginPatterns("*");
    }
}
