package io.github.xiaowuiot.vehicle.access;

import io.github.xiaowuiot.vehicle.access.auth.InMemoryDeviceAuthenticator;
import io.github.xiaowuiot.vehicle.access.command.OfflineCommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.CoreAutoConfiguration;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 接入角色的兜底 Bean。自动配置在应用自己的配置之后处理，平台模块提供了实现时这里自动让位。
 */
@AutoConfiguration(after = CoreAutoConfiguration.class)
@ConditionalOnHubRole(HubRole.ACCESS)
public class AccessAutoConfiguration {

    /** 没有平台模块时：全部允许注册，鉴权码在内存里。 */
    @Bean
    @ConditionalOnMissingBean(DeviceAuthenticator.class)
    InMemoryDeviceAuthenticator inMemoryDeviceAuthenticator() {
        return new InMemoryDeviceAuthenticator();
    }

    /** 808 接入关闭时：指令网关仍然存在，所有终端都视为不在线。 */
    @Bean
    @ConditionalOnMissingBean(CommandGateway.class)
    CommandGateway offlineCommandGateway() {
        return new OfflineCommandGateway();
    }
}
