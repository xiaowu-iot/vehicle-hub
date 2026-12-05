package io.github.xiaowuiot.vehicle.access;

import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.vehicle.access.adas.AttachmentRequests;
import io.github.xiaowuiot.vehicle.access.jt808.LocationTranslator;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.CaptureWriter;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 接入角色的公共部分：会话（所有接入服务共用一个会话管理器）、上下线事件、原始报文记录、指标、阻塞任务。
 * 各协议的接入服务在 {@code Jt808AccessConfiguration}、{@code AdasAccessConfiguration}、
 * {@code EnergyAccessConfiguration} 里按开关装配。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.ACCESS)
@EnableConfigurationProperties(AccessProperties.class)
public class AccessConfiguration {

    @Bean
    LocalSessionRegistry accessSessionRegistry(HubProperties hub) {
        return new LocalSessionRegistry(new SessionManager(), String.valueOf(hub.getNodeId()));
    }

    @Bean
    AccessMetrics accessMetrics(ObjectProvider<MeterRegistry> registry) {
        return new AccessMetrics(registry.getIfAvailable());
    }

    @Bean(destroyMethod = "close")
    BlockingTasks accessBlockingTasks(AccessProperties props) {
        return new BlockingTasks("vh-access-io", props.getIoConcurrency());
    }

    @Bean
    DeviceResolver accessDeviceResolver(DeviceDirectory directory) {
        return new DeviceResolver(directory);
    }

    @Bean(destroyMethod = "close")
    InMemoryRawMessageLog accessRawMessageLog(AccessProperties props, HubProperties hub, ZoneId zone, Clock clock) {
        AccessProperties.RawLog cfg = props.getRawLog();
        CaptureWriter capture = new CaptureWriter(hub.getDataDir().resolve("capture"), zone, cfg.getCaptureQueue());
        return new InMemoryRawMessageLog(cfg.getPerTerminal(), cfg.getMaxTerminals(), cfg.getMaxFrameBytes(), capture,
                clock);
    }

    @Bean
    SessionEventPublisher accessSessionEvents(EventBus bus, DeviceResolver resolver, LocalSessionRegistry registry,
                                              AccessMetrics metrics, Clock clock) {
        SessionEventPublisher publisher = new SessionEventPublisher(bus, resolver, registry, metrics, clock);
        registry.manager().addListener(publisher);
        return publisher;
    }

    @Bean
    AttachmentRequests accessAttachmentRequests() {
        return new AttachmentRequests();
    }

    @Bean
    LocationTranslator accessLocationTranslator(ProtocolZone protocolZone) {
        return new LocationTranslator(protocolZone.zone());
    }
}
