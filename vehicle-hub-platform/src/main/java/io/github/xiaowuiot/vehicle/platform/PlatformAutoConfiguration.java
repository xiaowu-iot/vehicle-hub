package io.github.xiaowuiot.vehicle.platform;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.track.JdbcTrackStore;
import io.github.xiaowuiot.vehicle.platform.track.TrackStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 平台模块的兜底 Bean。都可以被应用自己的实现替换（例如把轨迹存到时序库）。
 */
@AutoConfiguration(after = JdbcTemplateAutoConfiguration.class)
public class PlatformAutoConfiguration {

    /** 默认轨迹存储：关系库按月分表。 */
    @Bean
    @ConditionalOnHubRole(HubRole.PLATFORM)
    @ConditionalOnMissingBean(TrackStore.class)
    @ConditionalOnBean(JdbcTemplate.class)
    JdbcTrackStore jdbcTrackStore(JdbcTemplate jdbc) {
        return new JdbcTrackStore(jdbc);
    }

    /**
     * 时间统一按 UTC 存进普通 TIMESTAMP 列（开发规范第 5 节）。用 putIfAbsent，应用显式配置过的以应用为准。
     * 和自己用 JdbcTemplate 写的轨迹、影子表保持同一套约定，跨库迁移时不受服务器时区影响。
     */
    @Bean
    HibernatePropertiesCustomizer vehicleHubUtcTimestamps() {
        return props -> {
            props.putIfAbsent("hibernate.jdbc.time_zone", "UTC");
            props.putIfAbsent("hibernate.type.preferred_instant_jdbc_type", "TIMESTAMP");
        };
    }
}
