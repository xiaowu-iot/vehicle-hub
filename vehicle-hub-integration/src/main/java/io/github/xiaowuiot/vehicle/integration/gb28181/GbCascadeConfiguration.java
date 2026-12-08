package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.video.CascadeMedia;
import io.github.xiaowuiot.vehicle.core.video.VideoCatalog;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/**
 * GB/T 28181 级联（{@code vh.integration.gb28181-cascade.enabled}，默认开）：车辆目录找平台角色的 {@link VideoCatalog}，
 * 推流找媒体角色的 {@link CascadeMedia}，单机部署时都在本进程里。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.INTEGRATION)
@ConditionalOnProperty(prefix = "vh.integration.gb28181-cascade", name = "enabled", matchIfMissing = true)
public class GbCascadeConfiguration {

    @Bean
    GbCascadeCatalog gbCascadeCatalog(ObjectProvider<VideoCatalog> videos, GbCascadeCodes codes,
                                      ObjectProvider<SessionRegistry> sessions, ProtocolZone zone) {
        VideoCatalog delegate = new VideoCatalog() {
            @Override
            public List<Org> orgs() {
                return videos.getIfAvailable(() -> VideoCatalog.NONE).orgs();
            }

            @Override
            public List<VideoVehicle> vehicles() {
                return videos.getIfAvailable(() -> VideoCatalog.NONE).vehicles();
            }
        };
        return new GbCascadeCatalog(delegate, codes, terminalId -> {
            SessionRegistry r = sessions.getIfAvailable();
            return r == null || r.isOnline(terminalId);
        }, zone.zone());
    }

    @Bean(destroyMethod = "close")
    GbCascadeService gbCascadeService(GbCascadeUpstreamRepository repo, SecretCipher cipher, TransactionTemplate tx,
                                      GbCascadeCatalog catalog, ObjectProvider<CascadeMedia> media, EventBus bus,
                                      IntegrationProperties props, HubProperties hub, Clock clock) {
        IntegrationProperties.Gb28181Cascade p = props.getGb28181Cascade();
        String host = p.getHost() == null || p.getHost().isBlank() ? hub.getPublicHost() : p.getHost().trim();
        return new GbCascadeService(
                () -> tx.execute(s -> repo.findByEnabledTrue().stream()
                        .map(u -> CascadeConfig.of(u, cipher.decrypt(u.getPassword())))
                        .toList()),
                catalog, () -> media.getIfAvailable(() -> CascadeMedia.NONE), bus, p, host, clock,
                task -> Thread.ofVirtual().name("vh-gb-cascade").start(task));
    }

    @Bean
    GbCascadeLifecycle gbCascadeLifecycle(GbCascadeService service) {
        return new GbCascadeLifecycle(service);
    }
}
