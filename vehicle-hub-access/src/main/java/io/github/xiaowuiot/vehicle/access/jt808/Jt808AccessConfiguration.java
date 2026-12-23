package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.adas.AttachmentRequests;
import io.github.xiaowuiot.vehicle.access.command.Jt808CommandGateway;
import io.github.xiaowuiot.vehicle.access.command.Jt808CommandTranslator;
import io.github.xiaowuiot.vehicle.access.command.Jt808ReplyTranslator;
import io.github.xiaowuiot.vehicle.access.command.LateReplies;
import io.github.xiaowuiot.vehicle.access.command.ResourceListWaits;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 808 接入：接入服务、鉴权适配、上行事件、指令网关（{@code vh.access.jt808.enabled}，默认开启）。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.ACCESS)
@ConditionalOnProperty(prefix = "vh.access.jt808", name = "enabled", havingValue = "true", matchIfMissing = true)
public class Jt808AccessConfiguration {

    @Bean
    Jt808AuthAdapter jt808AuthAdapter(DeviceAuthenticator authenticator) {
        return new Jt808AuthAdapter(authenticator);
    }

    @Bean
    LateReplies jt808LateReplies(Clock clock) {
        return new LateReplies(clock);
    }

    @Bean
    ResourceListWaits jt808ResourceListWaits() {
        return new ResourceListWaits();
    }

    @Bean
    Jt808UplinkHandler jt808UplinkHandler(EventBus bus, DeviceResolver resolver, LocationTranslator translator,
                                          FileStore fileStore, BlockingTasks blockingTasks, LateReplies lateReplies,
                                          ResourceListWaits resourceLists, Clock clock) {
        return new Jt808UplinkHandler(bus, resolver, translator, fileStore, blockingTasks, clock, lateReplies,
                resourceLists);
    }

    @Bean
    Jt808AccessServer jt808AccessServer(AccessProperties props, LocalSessionRegistry registry, Jt808AuthAdapter auth,
                                        Jt808UplinkHandler uplink, InMemoryRawMessageLog rawLog, EventBus bus,
                                        DeviceResolver resolver, SessionEventPublisher sessionEvents,
                                        AccessMetrics metrics, Clock clock) {
        Jt808FrameTap frameTap = new Jt808FrameTap(rawLog, bus, resolver, metrics, clock);
        Jt808MessageTap messageTap = new Jt808MessageTap(sessionEvents);
        return new Jt808AccessServer(props.getJt808(), registry.manager(), auth, uplink, frameTap, messageTap, metrics);
    }

    @Bean(destroyMethod = "close")
    Jt808CommandGateway jt808CommandGateway(Jt808AccessServer server, LocalSessionRegistry registry,
                                            LocationTranslator translator, AttachmentRequests attachmentRequests,
                                            EventBus bus, DeviceResolver resolver, LateReplies lateReplies,
                                            ResourceListWaits resourceLists, Clock clock) {
        return new Jt808CommandGateway(server::commandSender, registry.manager(), new Jt808CommandTranslator(),
                new Jt808ReplyTranslator(translator), attachmentRequests, bus, resolver, lateReplies,
                resourceLists, clock);
    }
}
