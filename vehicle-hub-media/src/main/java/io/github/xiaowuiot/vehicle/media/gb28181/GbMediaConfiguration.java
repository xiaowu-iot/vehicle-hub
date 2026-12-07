package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettingsSource;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 国标点播（{@code vh.media.gb28181.enabled}，默认开启）：信令找接入角色的 {@link GbSignaling}，
 * 收流和分发交给 ZLMediaKit（连接参数和视频转发共用）。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.MEDIA)
@ConditionalOnProperty(prefix = "vh.media.gb28181", name = "enabled", havingValue = "true", matchIfMissing = true)
public class GbMediaConfiguration {

    @Bean
    GbMediaSettingsSource gb28181MediaSettings(MediaProperties props, HubProperties hub,
                                               ObjectProvider<RuntimeSettings> runtime) {
        return new GbMediaSettingsSource(runtime::getIfAvailable, props.getGb28181(), hub.getPublicHost());
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GbPlayManager gb28181PlayManager(GbSignaling signaling, ZlmClient zlm, ForwardSettingsSource forward,
                                     GbMediaSettingsSource settings, Clock clock, MediaProperties props) {
        return new GbPlayManager(signaling, zlm, forward, settings, clock, props.getGb28181().getStartupTimeout());
    }

    @Bean
    GbHooks gb28181Hooks(ForwardSettingsSource forward, GbMediaSettingsSource settings, PlayTokenService tokens,
                         GbPlayManager manager) {
        return new GbHooks(forward, settings, tokens, manager,
                task -> Thread.ofVirtual().name("vh-gb28181-invite").start(task));
    }

    @Bean
    GbPlayService gb28181PlayService(ForwardSettingsSource forward, GbMediaSettingsSource settings,
                                     PlayTokenService tokens, GbPlayManager manager, AccessGuard guard) {
        return new GbPlayService(forward, settings, tokens, manager, guard);
    }

    @Bean
    GbMediaEvents gb28181MediaEvents(EventBus bus, GbPlayManager manager) {
        return new GbMediaEvents(bus, manager);
    }
}
