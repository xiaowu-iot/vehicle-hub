package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * GB/T 32960（{@code vh.access.gb32960.enabled}）、HJ 1239（{@code vh.access.hj1239.enabled}）、
 * HJ 1322（{@code vh.access.hj1322.enabled}）接入，默认都开启。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.ACCESS)
public class EnergyAccessConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "vh.access.gb32960", name = "enabled", havingValue = "true", matchIfMissing = true)
    EnergyAccessServer gb32960AccessServer(AccessProperties props, Context ctx) {
        return ctx.server(EnergyDialect.GB32960, props.getGb32960());
    }

    @Bean
    @ConditionalOnProperty(prefix = "vh.access.hj1239", name = "enabled", havingValue = "true", matchIfMissing = true)
    EnergyAccessServer hj1239AccessServer(AccessProperties props, Context ctx) {
        return ctx.server(EnergyDialect.HJ1239, props.getHj1239());
    }

    @Bean
    @ConditionalOnProperty(prefix = "vh.access.hj1322", name = "enabled", havingValue = "true", matchIfMissing = true)
    EnergyAccessServer hj1322AccessServer(AccessProperties props, Context ctx) {
        return ctx.server(EnergyDialect.HJ1322, props.getHj1322());
    }

    @Bean
    Context energyAccessContext(LocalSessionRegistry registry, SessionEventPublisher sessionEvents,
                                DeviceResolver resolver, InMemoryRawMessageLog rawLog, EventBus bus,
                                AccessMetrics metrics, ProtocolZone protocolZone, Clock clock) {
        return new Context(registry, sessionEvents, resolver, rawLog, bus, metrics, protocolZone.zone(), clock);
    }

    /** 两个服务共用的依赖，避免每个 Bean 方法重复一长串参数。 */
    record Context(LocalSessionRegistry registry, SessionEventPublisher sessionEvents, DeviceResolver resolver,
                   InMemoryRawMessageLog rawLog, EventBus bus, AccessMetrics metrics, ZoneId zone, Clock clock) {

        EnergyAccessServer server(EnergyDialect dialect, AccessProperties.Energy config) {
            EnergyFrameTap tap = new EnergyFrameTap(dialect, registry.manager(), resolver, rawLog, bus, metrics, clock);
            EnergyUplinkHandler uplink = new EnergyUplinkHandler(dialect, config.isPublishLocation(), sessionEvents,
                    resolver, bus, zone, clock);
            return new EnergyAccessServer(dialect, config, registry.manager(), tap, uplink, metrics, clock.withZone(zone));
        }
    }
}
