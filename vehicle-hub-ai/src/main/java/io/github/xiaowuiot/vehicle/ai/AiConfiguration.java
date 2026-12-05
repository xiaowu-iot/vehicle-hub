package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * AI 与 Agent 模块主配置。AI 是在平台之上做事（查台账、下指令都要平台的服务和权限），所以跟随 {@code platform} 角色；
 * 互联模块的服务（推送、809）按可选依赖使用，没启用互联角色时相关工具自动下线。
 * <p>
 * 模块内组件各自带 {@code @ConditionalOnHubRole(PLATFORM)}，由应用的组件扫描发现。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.PLATFORM)
@EnableConfigurationProperties(AiProperties.class)
public class AiConfiguration {

    /** 状态接口不拦：前端要靠它知道 AI 有没有开、要不要显示入口。 */
    @Bean
    WebMvcConfigurer aiGateInterceptor(AiGate gate) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(gate).addPathPatterns("/api/v1/ai/**").excludePathPatterns("/api/v1/ai/status");
            }
        };
    }
}
