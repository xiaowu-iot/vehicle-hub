package io.github.xiaowuiot.vehicle.integration;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;

/**
 * 平台互联模块主配置：数据推送中心、808 转发、JT/T 809 上下级平台。只在启用了 {@code integration} 角色的进程里装配。
 * <p>
 * 模块里的组件（服务、控制器）各自带 {@code @ConditionalOnHubRole(INTEGRATION)}，由应用的组件扫描发现；
 * 这里只放模块内共享的基础设施。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.INTEGRATION)
@EnableConfigurationProperties(IntegrationProperties.class)
public class IntegrationConfiguration {

    @Bean(destroyMethod = "close")
    NettyResources integrationNetty(IntegrationProperties props) {
        return new NettyResources(props.getIoThreads());
    }

    /**
     * 出站地址检查。开了模拟上级平台时放行它监听的那个地址：809 链路要连它联调，而它默认只监听本机。
     */
    @Bean
    OutboundGuard integrationOutboundGuard(IntegrationProperties props) {
        IntegrationProperties.Outbound policy = props.getOutbound();
        var mock = props.getJt809().getMockUpper();
        if (mock.isEnabled() && mock.getBindAddress() != null && !mock.getBindAddress().isBlank()) {
            IntegrationProperties.Outbound copy = new IntegrationProperties.Outbound();
            copy.setAllowLoopback(policy.isAllowLoopback());
            copy.setAllowLinkLocal(policy.isAllowLinkLocal());
            copy.setAllowPrivate(policy.isAllowPrivate());
            copy.setDenyCidrs(policy.getDenyCidrs());
            copy.setAllowCidrs(new ArrayList<>(policy.getAllowCidrs()));
            String bind = mock.getBindAddress().trim();
            // 监听所有网卡或写成 localhost 时，本机联调连的是 127.0.0.1
            copy.getAllowCidrs().add(switch (bind) {
                case "0.0.0.0", "::", "localhost" -> "127.0.0.1";
                default -> bind;
            });
            policy = copy;
        }
        return new OutboundGuard(policy);
    }

    @Bean(destroyMethod = "close")
    IntegrationTasks integrationTasks() {
        return new IntegrationTasks();
    }
}
