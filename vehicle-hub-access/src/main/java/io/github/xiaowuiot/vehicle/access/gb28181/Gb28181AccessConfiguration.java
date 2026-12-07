package io.github.xiaowuiot.vehicle.access.gb28181;

import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * GB/T 28181 接入（{@code vh.access.gb28181.enabled}，默认开启）。服务本身实现了 core 的 {@code GbSignaling}，
 * 媒体、平台模块直接注入使用；在线设备挂进会话登记表。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.ACCESS)
@ConditionalOnProperty(prefix = "vh.access.gb28181", name = "enabled", havingValue = "true", matchIfMissing = true)
public class Gb28181AccessConfiguration {

    @Bean
    GbAccessSettingsSource gb28181AccessSettings(AccessProperties props, HubProperties hub,
                                                 ObjectProvider<RuntimeSettings> runtime) {
        return new GbAccessSettingsSource(runtime::getIfAvailable, props.getGb28181(), hub.getPublicHost());
    }

    @Bean
    Gb28181AccessServer gb28181AccessServer(AccessProperties props, GbAccessSettingsSource settings,
                                            GbCredentials credentials, DeviceResolver resolver,
                                            InMemoryRawMessageLog rawLog, EventBus bus, AccessMetrics metrics,
                                            BlockingTasks blocking, ProtocolZone zone, Clock clock,
                                            LocalSessionRegistry registry) {
        Gb28181AccessServer server = new Gb28181AccessServer(props.getGb28181(), settings, credentials, resolver,
                rawLog, bus, metrics, blocking, zone.zone(), clock, registry.nodeId());
        registry.addSource(server);
        return server;
    }
}
