package io.github.xiaowuiot.vehicle.access.adas;

import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 主动安全报警附件：附件服务（{@code vh.access.adas.enabled}）和自动下发 0x9208（{@code vh.access.adas.auto-fetch}），默认都开启。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.ACCESS)
@ConditionalOnProperty(prefix = "vh.access.adas", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AdasAccessConfiguration {

    @Bean
    AttachmentAccessServer attachmentAccessServer(AccessProperties props, FileStore fileStore,
                                                  BlockingTasks blockingTasks, AttachmentRequests requests,
                                                  DeviceResolver resolver, EventBus bus, AccessMetrics metrics,
                                                  Clock clock) {
        return new AttachmentAccessServer(props.getAdas(), fileStore, blockingTasks, requests, resolver, bus, metrics,
                clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "vh.access.adas", name = "auto-fetch", havingValue = "true", matchIfMissing = true)
    AttachmentFetcher attachmentFetcher(AccessProperties props, HubProperties hub, EventBus bus,
                                        ObjectProvider<CommandGateway> gateway, AttachmentAccessServer server) {
        // 端口每次下发时现取：监听端口配成 0 时，启动之后才知道实际端口
        return new AttachmentFetcher(bus, gateway, hub.getPublicHost(), server::publicPort,
                props.getAdas().getFetchDedupWindow());
    }
}
