package io.github.xiaowuiot.vehicle.core.config;

import io.github.xiaowuiot.vehicle.core.common.IdGenerator;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.LocalEventBus;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.core.storage.LocalFileStore;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 共享内核的默认装配：事件总线、ID 生成器、本地文件存储、时钟。都可以被应用自己的 Bean 覆盖。
 */
@AutoConfiguration
@EnableConfigurationProperties(HubProperties.class)
public class CoreAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(EventBus.class)
    LocalEventBus eventBus(ObjectProvider<MeterRegistry> meters) {
        return new LocalEventBus(meters.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    IdGenerator idGenerator(HubProperties props) {
        IdGenerator generator = new IdGenerator(props.getNodeId());
        Ids.install(generator);
        return generator;
    }

    /** 没有平台模块（只跑接入或媒体角色）时不做数据权限限制，由前置网关负责认证。 */
    @Bean
    @ConditionalOnMissingBean(AccessGuard.class)
    AccessGuard allowAllAccessGuard() {
        return new AccessGuard() {
            @Override
            public Optional<CurrentUser> currentUser() {
                return Optional.empty();
            }

            @Override
            public void checkTerminal(String terminalId) {
            }

            @Override
            public void checkVehicle(long vehicleId) {
            }

            @Override
            public boolean hasPermission(String permission) {
                return true;
            }

            @Override
            public Predicate<Long> orgFilter() {
                return org -> true;
            }
        };
    }

    /**
     * 多语言文案，Bean 名必须是 messageSource：Bean Validation 的 {@code message = "{key}"} 和 Spring 的文案解析都用它。
     * 和 {@link Messages} 是同一个实例，代码里直接用 Messages 的静态方法。
     */
    @Bean
    @ConditionalOnMissingBean(name = "messageSource")
    MessageSource messageSource(HubProperties props) {
        Messages.setDefaultLocale(Messages.parse(props.getLocale()));
        return Messages.source();
    }

    /** vh.public-host 还是回环地址时，启动完成后提醒一次。 */
    @Bean
    PublicHostCheck publicHostCheck(HubProperties props) {
        return new PublicHostCheck(props);
    }

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    ZoneId hubZone(HubProperties props) {
        return ZoneId.of(props.getZone());
    }

    @Bean
    @ConditionalOnMissingBean
    ProtocolZone protocolZone(HubProperties props) {
        return new ProtocolZone(ZoneId.of(props.getProtocolZone()));
    }

    @Bean
    @ConditionalOnMissingBean(FileStore.class)
    @ConditionalOnProperty(prefix = "vh.storage", name = "type", havingValue = "local", matchIfMissing = true)
    FileStore localFileStore(HubProperties props) throws IOException {
        var dir = props.getStorage().getLocalDir() != null ? props.getStorage().getLocalDir()
                : props.getDataDir().resolve("files");
        return new LocalFileStore(dir, ZoneId.of(props.getZone()));
    }

    @Bean
    @ConditionalOnMissingBean(DeviceDirectory.class)
    DeviceDirectory noDeviceDirectory() {
        return DeviceDirectory.NONE;
    }

    /** 没有接入角色或国标接入关闭时：国标设备都不在线。 */
    @Bean
    @ConditionalOnMissingBean(GbSignaling.class)
    GbSignaling noGbSignaling() {
        return GbSignaling.NONE;
    }

    /** 没有平台模块时：国标设备都按未登记处理（是否放行看接入层的「自动接入」配置）。 */
    @Bean
    @ConditionalOnMissingBean(GbCredentials.class)
    GbCredentials noGbCredentials() {
        return GbCredentials.NONE;
    }
}
